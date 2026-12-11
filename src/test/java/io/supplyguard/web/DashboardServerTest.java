package io.supplyguard.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.agent.RecordingAdapter;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.sim.SimulatedWorld;
import io.supplyguard.sim.Simulation;
import io.supplyguard.sim.TelemetrySimulator;
import io.supplyguard.store.Database;
import io.supplyguard.store.PolicyVersions;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The read-only dashboard (SRS 3.3, FR-20). Partitions: empty database, database after a run;
 * route: page, asset, API, unknown; method: GET, other; query: valid limit, too large, repository
 * filter, duplicates shown or hidden.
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
    void serverRefusesToListenOnAnythingButLoopback() {
        try (Database db = Database.open(dir.resolve("l.db"), Clock.systemUTC())) {
            org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalArgumentException.class,
                    () -> DashboardServer.start(db, new InetSocketAddress("0.0.0.0", 0)));
        }
    }
}
