package io.supplyguard.intake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * T7.1, T7.2, FR-1, NFR-3. Talks to the server over loopback only. Partitions. signature: valid,
 * wrong, missing, malformed; event: ping, push to default branch, push to agent branch, push to
 * another branch, unknown repository, deleted branch, other event; delivery: first, repeated;
 * method: POST, GET; size: normal, too large.
 */
@Tag("blackbox")
class WebhookServerTest {
    private static final String SECRET = "test-secret";
    private static final String SHA = "3f786850e387550fdab836ed7e6dc881de23001b";
    private final List<TelemetryRecord> received = new CopyOnWriteArrayList<>();
    private final Set<String> keys = new HashSet<>();
    private WebhookServer server;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        server =
                WebhookServer.start(
                        new InetSocketAddress("127.0.0.1", 0),
                        SECRET,
                        Set.of("me/demo"),
                        r -> {
                            received.add(r);
                            return keys.add(r.repo() + r.attributes().get("sha"));
                        },
                        Clock.systemUTC());
    }

    @AfterEach
    void stop() {
        server.close();
    }

    static String push(String repo, String ref, String sha, boolean deleted) {
        return "{\"ref\":\""
                + ref
                + "\",\"after\":\""
                + sha
                + "\",\"deleted\":"
                + deleted
                + ",\"repository\":{\"full_name\":\""
                + repo
                + "\",\"default_branch\":\"main\",\"fork\":false}}";
    }

    static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder sb = new StringBuilder("sha256=");
        for (byte b : mac.doFinal(body.getBytes(StandardCharsets.UTF_8))) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private HttpResponse<String> post(String event, String body, String signature)
            throws Exception {
        HttpRequest.Builder b =
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/webhook"))
                        .header("X-GitHub-Event", event)
                        .header("X-GitHub-Delivery", "d-1")
                        .POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) {
            b.header("X-Hub-Signature-256", signature);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void t71_signatureIsChecked() throws Exception {
        String body = push("me/demo", "refs/heads/main", SHA, false);
        assertEquals(202, post("push", body, sign(body)).statusCode());
        assertEquals(401, post("push", body, sign(body + " ")).statusCode());
        assertEquals(401, post("push", body, null).statusCode());
        assertEquals(401, post("push", body, "sha1=0000").statusCode());
        assertEquals(1, received.size());
        TelemetryRecord r = received.get(0);
        assertEquals(EventType.PUSH, r.type());
        assertEquals("me/demo", r.repo());
        assertEquals(SHA, r.attributes().get("sha"));
    }

    @Test
    void t72_redeliveryGivesOneEvent() throws Exception {
        String body = push("me/demo", "refs/heads/main", SHA, false);
        HttpResponse<String> first = post("push", body, sign(body));
        HttpResponse<String> again = post("push", body, sign(body));
        assertEquals(202, first.statusCode());
        assertEquals(202, again.statusCode());
        assertTrue(again.body().contains("duplicate"));
        assertEquals(1, keys.size());
    }

    @Test
    void fr1_ignoredEventsAreAcknowledgedButNotQueued() throws Exception {
        List<String> bodies = new ArrayList<>();
        bodies.add(push("me/demo", "refs/heads/supplyguard/fix-x", "s1", false));
        bodies.add(push("me/demo", "refs/heads/feature/x", "s2", false));
        bodies.add(push("other/repo", "refs/heads/main", "s3", false));
        bodies.add(
                push(
                        "me/demo",
                        "refs/heads/main",
                        "0000000000000000000000000000000000000000",
                        true));
        for (String b : bodies) {
            HttpResponse<String> r = post("push", b, sign(b));
            assertEquals(202, r.statusCode());
            assertTrue(r.body().contains("ignored"), r.body());
        }
        String pr = "{\"action\":\"opened\"}";
        assertEquals(202, post("pull_request", pr, sign(pr)).statusCode());
        String ping = "{\"zen\":\"hi\"}";
        assertEquals(200, post("ping", ping, sign(ping)).statusCode());
        assertTrue(received.isEmpty());
    }

    @Test
    void fr1_wrongMethodAndHugeBodiesAreRefused() throws Exception {
        HttpResponse<String> get =
                http.send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                "http://127.0.0.1:" + server.port() + "/webhook"))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(405, get.statusCode());
        String huge = "x".repeat(WebhookServer.MAX_BODY_BYTES + 1);
        assertEquals(413, post("push", huge, sign(huge)).statusCode());
        String bad = "{not json";
        assertEquals(400, post("push", bad, sign(bad)).statusCode());
    }
}
