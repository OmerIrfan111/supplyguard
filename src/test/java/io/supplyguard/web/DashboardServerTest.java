package io.supplyguard.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.agent.RecordingAdapter;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Severity;
import io.supplyguard.notifier.Message;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.sim.SimulatedWorld;
import io.supplyguard.sim.Simulation;
import io.supplyguard.sim.TelemetrySimulator;
import io.supplyguard.store.Database;
import io.supplyguard.store.Outbox;
import io.supplyguard.store.PolicyVersions;
import io.supplyguard.store.Reports;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The read-only dashboard (SRS 3.3, FR-20). Partitions: empty database, database after a run;
 * route: page, asset, API, unknown; method: GET, other; query: valid limit, too large, repository
 * filter, duplicates shown or hidden; policy: none, active (comment and rule lines); outbox: empty,
 * sent, pending, retrying; reports: none, one; asset: bundled font and its licence.
 */
@Tag("blackbox")
class DashboardServerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    @TempDir Path dir;

    private HttpResponse<String> get(DashboardServer server, String path) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void runSimulation(Database db) throws Exception {
        PolicyHolder holder = new PolicyHolder(new PolicyVersions(db));
        holder.reload(Files.readString(Path.of("policies/default.policy")));
        Simulation sim =
                new Simulation(db, SimulatedWorld.demo(), holder, new RecordingAdapter(), 3);
        sim.start();
        for (var r :
                new TelemetrySimulator(
                                42, SimulatedWorld.demo(), Instant.parse("2026-12-12T09:00:00Z"))
                        .take(80)) {
            sim.submit(r);
        }
        assertTrue(sim.awaitIdle(Duration.ofSeconds(60)));
        sim.shutdown(Duration.ofSeconds(10));
    }

    @Test
    void emptyDatabaseGivesZeroCountsAndNoPolicy() throws Exception {
        try (Database db = Database.open(dir.resolve("e.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            JsonNode summary = JSON.readTree(get(server, "/api/summary").body());
            assertEquals(0, summary.path("queue").path("done").asInt(-1));
            assertTrue(summary.path("policy").isNull());
            assertEquals(0, JSON.readTree(get(server, "/api/findings").body()).size());
            assertEquals(0, JSON.readTree(get(server, "/api/audit").body()).path("rows").size());
        }
    }

    @Test
    void afterARunTheApiShowsQueueActionsFindingsAndAudit() throws Exception {
        try (Database db = Database.open(dir.resolve("r.db"), Clock.systemUTC())) {
            runSimulation(db);
            try (DashboardServer server =
                    DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
                JsonNode summary = JSON.readTree(get(server, "/api/summary").body());
                assertTrue(summary.path("queue").path("done").asInt() > 0);
                assertEquals(64, summary.path("policy").path("hash").asText().length());
                assertEquals(5, summary.path("policy").path("rules").asInt());
                assertTrue(
                        summary.path("actions").path("OPEN_FIX_PR").path("SUCCEEDED").asInt() > 0);
                assertTrue(summary.path("decisions").asInt() > 0);

                JsonNode findings = JSON.readTree(get(server, "/api/findings").body());
                assertEquals(9, findings.size());
                JsonNode first = findings.get(0);
                assertFalse(first.path("package").asText().isEmpty());
                assertFalse(first.path("severity").asText().isEmpty());

                JsonNode hidden = JSON.readTree(get(server, "/api/audit?limit=500").body());
                for (JsonNode row : hidden.path("rows")) {
                    assertFalse(row.path("outcome").asText().equals("DUPLICATE"));
                }
                assertTrue(hidden.path("duplicatesHidden").asInt() > 0);
                JsonNode all =
                        JSON.readTree(get(server, "/api/audit?limit=5&duplicates=show").body());
                assertEquals(5, all.path("rows").size());
                JsonNode one =
                        JSON.readTree(
                                get(server, "/api/audit?repo=sim%2Fops-cli&duplicates=show")
                                        .body());
                for (JsonNode row : one.path("rows")) {
                    assertEquals("sim/ops-cli", row.path("repo").asText());
                }
            }
        }
    }

    @Test
    void pageAndAssetsAreServedWithSafeHeaders() throws Exception {
        try (Database db = Database.open(dir.resolve("h.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            HttpResponse<String> page = get(server, "/");
            assertEquals(200, page.statusCode());
            assertTrue(
                    page.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
            assertTrue(
                    page.headers()
                            .firstValue("Content-Security-Policy")
                            .orElse("")
                            .contains("default-src 'self'"));
            assertEquals("nosniff", page.headers().firstValue("X-Content-Type-Options").orElse(""));
            assertTrue(page.body().contains("SupplyGuard"));
            assertEquals(200, get(server, "/app.js").statusCode());
            assertEquals(200, get(server, "/app.css").statusCode());
        }
    }

    @Test
    void unknownPathsOtherMethodsAndBadQueriesAreRefused() throws Exception {
        try (Database db = Database.open(dir.resolve("b.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            assertEquals(404, get(server, "/../pom.xml").statusCode());
            assertEquals(404, get(server, "/api/secrets").statusCode());
            assertEquals(400, get(server, "/api/audit?limit=abc").statusCode());
            assertEquals(400, get(server, "/api/audit?limit=100000").statusCode());
            HttpResponse<String> post =
                    http.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    "http://127.0.0.1:"
                                                            + server.port()
                                                            + "/api/summary"))
                                    .POST(HttpRequest.BodyPublishers.ofString("x"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(405, post.statusCode());
        }
    }

    @Test
    void policyEndpointGivesTheActiveTextLineByLine() throws Exception {
        try (Database db = Database.open(dir.resolve("p.db"), Clock.systemUTC())) {
            try (DashboardServer server =
                    DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
                assertTrue(
                        JSON.readTree(get(server, "/api/policy").body()).path("policy").isNull());
            }
            new PolicyHolder(new PolicyVersions(db))
                    .reload(Files.readString(Path.of("policies/default.policy")));
            try (DashboardServer server =
                    DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
                JsonNode p = JSON.readTree(get(server, "/api/policy").body()).path("policy");
                assertEquals(64, p.path("hash").asText().length());
                JsonNode lines = p.path("lines");
                assertEquals(7, lines.size());
                assertEquals(2, lines.get(1).path("n").asInt());
                assertTrue(lines.get(1).path("text").asText().startsWith("IF severity >= HIGH"));
                assertTrue(lines.get(0).path("comment").asBoolean());
                assertFalse(lines.get(1).path("comment").asBoolean());
            }
        }
    }

    @Test
    void summaryCountsAlertsInTheOutboxAndSavedReports() throws Exception {
        try (Database db = Database.open(dir.resolve("o.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            JsonNode empty = JSON.readTree(get(server, "/api/summary").body());
            assertEquals(0, empty.path("outbox").path("pending").asInt(-1));
            assertEquals(0, empty.path("reports").path("count").asInt(-1));
            assertTrue(empty.path("reports").path("latest").isNull());

            Outbox outbox = new Outbox(db);
            Message m = new Message("k1", Severity.HIGH, "s", "b");
            outbox.add(Channel.GITHUB, m);
            outbox.add(Channel.SLACK, m);
            outbox.add(Channel.SLACK, new Message("k2", Severity.LOW, "s", "b"));
            List<Outbox.Pending> due = outbox.due(Set.of(Channel.values()), 10);
            outbox.sent(due.get(0).id());
            outbox.failed(due.get(1).id(), "down", Instant.now().plusSeconds(60));
            new Reports(db).claim(LocalDate.of(2026, 12, 10));

            JsonNode s = JSON.readTree(get(server, "/api/summary").body());
            assertEquals(1, s.path("outbox").path("sent").asInt());
            assertEquals(2, s.path("outbox").path("pending").asInt());
            assertEquals(1, s.path("outbox").path("retrying").asInt());
            assertEquals(1, s.path("reports").path("count").asInt());
            assertEquals("2026-12-10", s.path("reports").path("latest").asText());
        }
    }

    @Test
    void bundledFontIsServedForOfflineUse() throws Exception {
        try (Database db = Database.open(dir.resolve("f.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            HttpResponse<byte[]> font =
                    http.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    "http://127.0.0.1:"
                                                            + server.port()
                                                            + "/fonts/archivo.ttf"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, font.statusCode());
            assertEquals("font/ttf", font.headers().firstValue("Content-Type").orElse(""));
            assertTrue(font.body().length > 100_000);
            assertTrue(get(server, "/fonts/OFL.txt").body().contains("SIL Open Font License"));
        }
    }

    @Test
    void serverRefusesToListenOnAnythingButLoopback() {
        try (Database db = Database.open(dir.resolve("l.db"), Clock.systemUTC())) {
            org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalArgumentException.class,
                    () -> DashboardServer.start(db, new InetSocketAddress("0.0.0.0", 0)));
        }
    }

    @Test
    void nfr3_onlyTheDashboardsOwnHostIsAnswered() throws Exception {
        try (Database db = Database.open(dir.resolve("h.db"), Clock.systemUTC());
                DashboardServer server =
                        DashboardServer.start(db, new InetSocketAddress("127.0.0.1", 0))) {
            int port = server.port();
            assertEquals("HTTP/1.1 200 OK", statusFor(port, "127.0.0.1:" + port));
            assertEquals("HTTP/1.1 200 OK", statusFor(port, "LOCALHOST:" + port));
            for (String host : new String[] {"evil.example:" + port, "evil.example", "127.0.0.1"}) {
                String status = statusFor(port, host);
                assertTrue(status.startsWith("HTTP/1.1 421"), host + " gave " + status);
            }
        }
    }

    /** Sends a raw request, because the JDK client does not let a test choose the Host header. */
    private static String statusFor(int port, String host) throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream()
                    .write(
                            ("GET /api/summary HTTP/1.1\r\nHost: "
                                            + host
                                            + "\r\nConnection: close\r\n\r\n")
                                    .getBytes(StandardCharsets.US_ASCII));
            return new BufferedReader(
                            new InputStreamReader(
                                    socket.getInputStream(), StandardCharsets.US_ASCII))
                    .readLine();
        }
    }
}
