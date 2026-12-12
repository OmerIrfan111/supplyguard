package io.supplyguard.intake;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.supplyguard.core.Checks;
import io.supplyguard.core.EventType;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.github.NewPullRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives GitHub webhooks on {@code POST /webhook} (FR-1, T7.1, T7.2).
 *
 * <p>The body is read up to {@link #MAX_BODY_BYTES} and its {@code X-Hub-Signature-256} HMAC is
 * checked in constant time before anything in it is read; a missing or wrong signature gives 401.
 * Only pushes to the default branch of a configured repository become events. Pushes to agent
 * branches (so the agent never reacts to itself), other branches, deletions, unknown repositories
 * and other event types are acknowledged with 202 and ignored. Pull request events are ignored on
 * purpose, so code from forks is never tested or fixed. A repeated delivery of the same commit is
 * dropped by the queue's de-duplication and answered "duplicate".
 *
 * <p>Thread safety: the handler keeps no state; the sink must be thread-safe.
 */
public final class WebhookServer implements AutoCloseable {
    /** Largest accepted body; GitHub caps payloads at 25 MB, but a push summary is far smaller. */
    public static final int MAX_BODY_BYTES = 1_048_576;

    private static final Logger LOG = LoggerFactory.getLogger(WebhookServer.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PREFIX = "sha256=";

    private final HttpServer server;
    private final ExecutorService executor;

    private WebhookServer(HttpServer server, ExecutorService executor) {
        this.server = server;
        this.executor = executor;
    }

    /**
     * Starts the receiver.
     *
     * @param address where to listen; use loopback behind a webhook relay
     * @param secret the shared webhook secret; never logged
     * @param repos configured repositories as owner/name
     * @param sink stores an event and tells whether it was new
     * @param clock gives receive times
     * @return the running server
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if secret is blank
     * @throws ServiceException if the port cannot be opened
     * @requires true
     * @ensures the server answers until close
     */
    public static WebhookServer start(
            InetSocketAddress address,
            String secret,
            Set<String> repos,
            Predicate<TelemetryRecord> sink,
            Clock clock) {
        return start(address, secret, Set.copyOf(repos)::contains, sink, clock);
    }

    /**
     * Starts the receiver with a changing set of repositories, such as those watched from the
     * dashboard (FR-21).
     *
     * @param address where to listen; use loopback behind a webhook relay
     * @param secret the shared webhook secret; never logged
     * @param watched tells whether a repository (owner/name, untrusted text) is watched now
     * @param sink stores an event and tells whether it was new
     * @param clock gives receive times
     * @return the running server
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if secret is blank
     * @throws ServiceException if the port cannot be opened
     * @requires watched and sink are thread-safe
     * @ensures the server answers until close
     */
    public static WebhookServer start(
            InetSocketAddress address,
            String secret,
            Predicate<String> watched,
            Predicate<TelemetryRecord> sink,
            Clock clock) {
        Checks.text(secret, "secret");
        Predicate<String> known = Objects.requireNonNull(watched, "watched");
        Objects.requireNonNull(sink, "sink");
        Objects.requireNonNull(clock, "clock");
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        try {
            HttpServer server = HttpServer.create(address, 0);
            ExecutorService executor = Executors.newFixedThreadPool(4);
            server.setExecutor(executor);
            server.createContext("/webhook", ex -> handle(ex, key, known, sink, clock));
            server.start();
            return new WebhookServer(server, executor);
        } catch (IOException e) {
            throw new ServiceException("Cannot listen on " + address, e);
        }
    }

    /**
     * Tells the port in use.
     *
     * @return the local port
     * @requires the server is running
     * @ensures nothing is mutated
     */
    public int port() {
        return server.getAddress().getPort();
    }

    /**
     * Stops the server.
     *
     * @requires true
     * @ensures no request is answered afterwards
     */
    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private static void handle(
            HttpExchange ex,
            byte[] key,
            Predicate<String> repos,
            Predicate<TelemetryRecord> sink,
            Clock clock)
            throws IOException {
        try (ex) {
            if (!"POST".equals(ex.getRequestMethod())) {
                ex.getResponseHeaders().add("Allow", "POST");
                reply(ex, 405, "method not allowed");
                return;
            }
            byte[] body = read(ex.getRequestBody());
            if (body == null) {
                reply(ex, 413, "too large");
                return;
            }
            if (!signed(key, body, ex.getRequestHeaders().getFirst("X-Hub-Signature-256"))) {
                reply(ex, 401, "bad signature");
                return;
            }
            String event = String.valueOf(ex.getRequestHeaders().getFirst("X-GitHub-Event"));
            if (event.equals("ping")) {
                reply(ex, 200, "pong");
                return;
            }
            if (!event.equals("push")) {
                reply(ex, 202, "ignored: event " + event.replaceAll("[^a-z_]", ""));
                return;
            }
            JsonNode push;
            try {
                push = JSON.readTree(body);
            } catch (JsonProcessingException e) {
                reply(ex, 400, "invalid JSON");
                return;
            }
            if (push == null || !push.isObject()) {
                reply(ex, 400, "invalid JSON");
                return;
            }
            String why = ignoreReason(push, repos);
            if (!why.isEmpty()) {
                reply(ex, 202, "ignored: " + why);
                return;
            }
            String repo = push.path("repository").path("full_name").asText();
            String sha = push.path("after").asText();
            TelemetryRecord record =
                    new TelemetryRecord(
                            "push-" + sha,
                            EventType.PUSH,
                            repo,
                            Map.of("sha", sha, "ref", push.path("ref").asText()),
                            clock.instant());
            boolean fresh = sink.test(record);
            LOG.info("Push {} of {} {}", sha, repo, fresh ? "queued" : "was a duplicate");
            reply(ex, 202, fresh ? "queued" : "duplicate");
        } catch (RuntimeException e) {
            LOG.warn("Webhook failed: {}", e.getClass().getSimpleName());
            reply(ex, 500, "error");
        }
    }

    private static String ignoreReason(JsonNode push, Predicate<String> repos) {
        JsonNode repository = push.path("repository");
        String repo = repository.path("full_name").asText("");
        String ref = push.path("ref").asText("");
        String sha = push.path("after").asText("");
        if (!repos.test(repo)) {
            return "unknown repository";
        }
        if (repository.path("fork").asBoolean(false)) {
            return "fork";
        }
        if (ref.startsWith("refs/heads/" + NewPullRequest.BRANCH_PREFIX)) {
            return "agent branch";
        }
        if (!ref.equals("refs/heads/" + repository.path("default_branch").asText("\u0000"))) {
            return "not the default branch";
        }
        if (push.path("deleted").asBoolean(false)
                || !sha.matches("[0-9a-f]{7,64}")
                || sha.matches("0+")) {
            return "deleted or no commit";
        }
        return "";
    }

    private static byte[] read(InputStream in) throws IOException {
        byte[] data = in.readNBytes(MAX_BODY_BYTES + 1);
        return data.length > MAX_BODY_BYTES ? null : data;
    }

    static boolean signed(byte[] key, byte[] body, String header) {
        if (header == null || !header.startsWith(PREFIX)) {
            return false;
        }
        byte[] given;
        try {
            given = HexFormat.of().parseHex(header.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return MessageDigest.isEqual(mac.doFinal(body), given);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 is missing", e);
        }
    }

    private static void reply(HttpExchange ex, int status, String text) throws IOException {
        byte[] b = ("{\"status\":\"" + text + "\"}").getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(b);
        }
    }
}
