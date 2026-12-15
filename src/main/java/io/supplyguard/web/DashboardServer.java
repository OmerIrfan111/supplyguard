package io.supplyguard.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ServiceException;
import io.supplyguard.store.Database;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A small web dashboard over the database (FR-20): the watched repositories and their problems,
 * queue state, actions, findings and the audit trail. When the running service passes a {@link
 * RepoControl}, it can also connect, scan and disconnect repositories (FR-21); otherwise it is
 * read-only.
 *
 * <p>Security: it listens on the loopback interface only and answers only requests whose Host is
 * that loopback address and port, so a web page that rebinds its own name to 127.0.0.1 cannot read
 * it. It serves a fixed list of files from the jar (no file system paths, so no path traversal) and
 * sends a strict Content Security Policy. The only changes are three POST endpoints, accepted only
 * with a JSON body of at most {@value #MAX_BODY_BYTES} bytes and an Origin equal to the dashboard
 * itself: a plain HTML form from another site cannot send JSON, and a script on another site cannot
 * send it without a CORS preflight, which this server never approves. The page inserts all data as
 * text, never as HTML, because repository names and advisory facts are untrusted.
 *
 * <p>Thread safety: requests run on virtual threads; the only shared state is the database, which
 * serializes access with its own lock, and immutable fields.
 */
public final class DashboardServer implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(DashboardServer.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Largest accepted POST body. */
    public static final int MAX_BODY_BYTES = 4096;

    private static final String READ_ONLY =
            "This dashboard only reads a database file. Start SupplyGuard with"
                    + " 'run --dashboard 8080' to connect repositories.";
    private static final Pattern IMAGE = Pattern.compile("[a-z0-9][a-z0-9._/:@-]{0,127}");
    private static final int MAX_COMMAND = 300;
    private static final String CSP =
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:;"
                    + " connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    private static final Map<String, String[]> ASSETS =
            Map.of(
                    "/", new String[] {"index.html", "text/html; charset=utf-8"},
                    "/index.html", new String[] {"index.html", "text/html; charset=utf-8"},
                    "/app.css", new String[] {"app.css", "text/css; charset=utf-8"},
                    "/app.js", new String[] {"app.js", "text/javascript; charset=utf-8"},
                    "/favicon.svg", new String[] {"favicon.svg", "image/svg+xml"},
                    "/fonts/archivo.ttf", new String[] {"fonts/archivo.ttf", "font/ttf"},
                    "/fonts/OFL.txt", new String[] {"fonts/OFL.txt", "text/plain; charset=utf-8"});

    private final HttpServer server;
    private final ExecutorService executor;
    private final DashboardData data;
    private final Optional<RepoControl> control;
    private volatile Set<String> hosts = Set.of();

    private DashboardServer(
            HttpServer server,
            ExecutorService executor,
            DashboardData data,
            Optional<RepoControl> control) {
        this.server = server;
        this.executor = executor;
        this.data = data;
        this.control = control;
    }

    /**
     * Starts serving.
     *
     * @param db the database to read
     * @param address where to listen; port 0 picks a free port
     * @return the running server
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if address is not a loopback address
     * @throws ServiceException if the port cannot be opened
     * @requires db stays open while the server runs
     * @ensures the server answers on {@link #port} until {@link #close}
     */
    public static DashboardServer start(Database db, InetSocketAddress address) {
        return start(db, address, Optional.empty());
    }

    /**
     * Starts serving, able to connect, scan and disconnect repositories through control (FR-21).
     *
     * @param db the database to read
     * @param address where to listen; port 0 picks a free port
     * @param control what the page may change, or empty for a read-only dashboard
     * @return the running server
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if address is not a loopback address
     * @throws ServiceException if the port cannot be opened
     * @requires db stays open while the server runs; control is thread-safe
     * @ensures the server answers on {@link #port} until {@link #close}
     */
    public static DashboardServer start(
            Database db, InetSocketAddress address, Optional<RepoControl> control) {
        Objects.requireNonNull(db, "db");
        Objects.requireNonNull(control, "control");
        Objects.requireNonNull(address, "address");
        if (address.getAddress() == null || !address.getAddress().isLoopbackAddress()) {
            throw new IllegalArgumentException(
                    "The dashboard listens on the loopback address only");
        }
        HttpServer http;
        try {
            http = HttpServer.create(address, 0);
        } catch (IOException e) {
            throw new ServiceException("Cannot open the dashboard port: " + e.getMessage(), e);
        }
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        DashboardServer server =
                new DashboardServer(http, executor, new DashboardData(db), control);
        int port = http.getAddress().getPort();
        server.hosts =
                Set.copyOf(
                        java.util.List.of(
                                "127.0.0.1:" + port,
                                "localhost:" + port,
                                "[::1]:" + port,
                                address.getAddress().getHostAddress() + ":" + port));
        http.createContext("/", server::handle);
        http.setExecutor(executor);
        http.start();
        return server;
    }

    /**
     * Tells the port in use.
     *
     * @return the port number
     * @requires the server is running
     * @ensures nothing is mutated
     */
    public int port() {
        return server.getAddress().getPort();
    }

    /**
     * Stops serving and ends the request threads.
     *
     * @requires true
     * @ensures the port is closed
     */
    @Override
    public void close() {
        server.stop(0);
        executor.close();
    }

    private void handle(HttpExchange exchange) {
        try (exchange) {
            Headers h = exchange.getResponseHeaders();
            h.set("Content-Security-Policy", CSP);
            h.set("X-Content-Type-Options", "nosniff");
            h.set("Referrer-Policy", "no-referrer");
            h.set(
                    "Cache-Control",
                    exchange.getRequestURI().getPath().startsWith("/fonts/")
                            ? "public, max-age=86400"
                            : "no-store");
            String host = exchange.getRequestHeaders().getFirst("Host");
            if (host == null || !hosts.contains(host.toLowerCase(Locale.ROOT))) {
                send(exchange, 421, "text/plain; charset=utf-8", bytes("Wrong host"));
                return;
            }
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && path.startsWith("/api/repos/")) {
                post(exchange, path, host);
                return;
            }
            if (!"GET".equals(method)) {
                h.set("Allow", "GET");
                send(exchange, 405, "text/plain; charset=utf-8", bytes("Only GET is allowed"));
                return;
            }
            try {
                switch (path) {
                    case "/api/repos" ->
                            json(
                                    exchange,
                                    data.repos(
                                            control.isPresent(),
                                            control.map(RepoControl::alertChannels)));
                    case "/api/summary" -> json(exchange, data.summary());
                    case "/api/findings" -> json(exchange, data.findings());
                    case "/api/policy" -> json(exchange, data.policy());
                    case "/api/audit" -> json(exchange, data.audit(query(exchange)));
                    case "/api/checks" -> json(exchange, data.checks(query(exchange)));
                    default -> asset(exchange, path);
                }
            } catch (IllegalArgumentException e) {
                send(exchange, 400, "text/plain; charset=utf-8", bytes(e.getMessage()));
            } catch (RuntimeException e) {
                LOG.warn("Dashboard request {} failed: {}", path, e.toString());
                send(exchange, 500, "text/plain; charset=utf-8", bytes("Internal error"));
            }
        } catch (IOException | UncheckedIOException e) {
            LOG.debug("Dashboard client went away: {}", e.toString());
        }
    }

    private void post(HttpExchange exchange, String path, String host) throws IOException {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin == null || !origin.equalsIgnoreCase("http://" + host)) {
            error(exchange, 403, "Changes are accepted from this dashboard's own page only");
            return;
        }
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("application/json")) {
            error(exchange, 415, "Send JSON");
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            error(exchange, 413, "Too large");
            return;
        }
        if (control.isEmpty()) {
            error(exchange, 503, READ_ONLY);
            return;
        }
        RepoControl c = control.get();
        try {
            JsonNode in = JSON.readTree(body);
            if (in == null || !in.isObject()) {
                throw new IllegalArgumentException("Send a JSON object");
            }
            String repo = repoName(in.path("repo").asText(""));
            ObjectNode out = JSON.createObjectNode();
            out.put("repo", repo);
            switch (path) {
                case "/api/repos/connect" -> {
                    RepoControl.Connected done = c.connect(repo, testSettings(in.path("test")));
                    out.put("defaultBranch", done.defaultBranch());
                    out.set("manifests", JSON.valueToTree(done.manifests()));
                    out.put("queued", done.queued());
                }
                case "/api/repos/scan" -> out.put("queued", c.scan(repo));
                case "/api/repos/disconnect" -> {
                    if (!c.disconnect(repo)) {
                        throw new IllegalArgumentException(
                                repo
                                        + " is not connected from this dashboard. A repository"
                                        + " listed in config.yaml is removed by editing the file.");
                    }
                }
                default -> {
                    error(exchange, 404, "Not found");
                    return;
                }
            }
            json(exchange, out);
        } catch (JsonProcessingException e) {
            error(exchange, 400, "Send valid JSON");
        } catch (IllegalArgumentException e) {
            error(exchange, 400, e.getMessage());
        } catch (ServiceException e) {
            error(exchange, 502, e.getMessage());
        } catch (RuntimeException e) {
            LOG.warn("Dashboard change {} failed: {}", path, e.toString());
            error(exchange, 500, "Internal error");
        }
    }

    /**
     * Turns what a person typed or pasted into owner/name: accepts owner/name, a github.com
     * address, with or without .git or a trailing slash.
     */
    static String repoName(String typed) {
        String t = typed.strip();
        for (String prefix :
                new String[] {"https://github.com/", "http://github.com/", "github.com/"}) {
            if (t.regionMatches(true, 0, prefix, 0, prefix.length())) {
                t = t.substring(prefix.length());
                break;
            }
        }
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        String[] parts = t.split("/");
        if (parts.length > 2) {
            t = parts[0] + "/" + parts[1];
        }
        if (t.endsWith(".git")) {
            t = t.substring(0, t.length() - 4);
        }
        if (t.isEmpty()) {
            throw new IllegalArgumentException("Type a repository as owner/name");
        }
        if (t.length() > 140 || !t.matches("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException(
                    "Type a repository as owner/name, for example octocat/hello-world");
        }
        return t;
    }

    private static Optional<AppConfig.TestSettings> testSettings(JsonNode test) {
        if (test.isMissingNode() || test.isNull()) {
            return Optional.empty();
        }
        String image = test.path("image").asText("").strip();
        String install = test.path("install").asText("").strip();
        String run = test.path("run").asText("").strip();
        if (image.isEmpty() && install.isEmpty() && run.isEmpty()) {
            return Optional.empty();
        }
        if (!IMAGE.matcher(image).matches()) {
            throw new IllegalArgumentException(
                    "The test image must be a Docker image name, such as python:3.12-slim");
        }
        for (String command : new String[] {install, run}) {
            if (command.isEmpty() || command.length() > MAX_COMMAND || command.contains("\n")) {
                throw new IllegalArgumentException(
                        "Give both test commands, each on one line of at most "
                                + MAX_COMMAND
                                + " characters");
            }
        }
        return Optional.of(new AppConfig.TestSettings(image, install, run));
    }

    private static void error(HttpExchange exchange, int status, String message)
            throws IOException {
        ObjectNode e = JSON.createObjectNode();
        e.put("error", message);
        send(exchange, status, "application/json; charset=utf-8", JSON.writeValueAsBytes(e));
    }

    private static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> out = new HashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String key =
                    URLDecoder.decode(
                            eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String value =
                    eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            out.put(key, value);
        }
        return out;
    }

    private static void json(HttpExchange exchange, Object body) throws IOException {
        send(exchange, 200, "application/json; charset=utf-8", JSON.writeValueAsBytes(body));
    }

    private static void asset(HttpExchange exchange, String path) throws IOException {
        String[] asset = ASSETS.get(path);
        if (asset == null) {
            send(exchange, 404, "text/plain; charset=utf-8", bytes("Not found"));
            return;
        }
        try (InputStream in = DashboardServer.class.getResourceAsStream("/dashboard/" + asset[0])) {
            if (in == null) {
                send(exchange, 404, "text/plain; charset=utf-8", bytes("Not found"));
                return;
            }
            send(exchange, 200, asset[1], in.readAllBytes());
        }
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] body)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
