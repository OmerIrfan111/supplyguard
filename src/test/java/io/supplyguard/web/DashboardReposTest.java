package io.supplyguard.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.CheckLog;
import io.supplyguard.store.CodeScans;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.WatchedRepos;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-21: the repositories view and the three changes the dashboard may make.
 *
 * <p>Partitions. GET /api/repos: empty, watched but never scanned, latest scan with problems,
 * latest scan with none (an earlier scan had some), repository only in history; POST guard: no
 * Origin, other Origin, not JSON, too large, read-only dashboard; input: owner/name, github.com
 * address with .git and slash, invalid name, test settings valid, invalid image, missing command;
 * control result: success, refused (400), GitHub unavailable (502); route: connect, scan,
 * disconnect, unknown. Boundary: body of exactly the limit and one byte over.
 */
@Tag("blackbox")
class DashboardReposTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = HttpClient.newHttpClient();
    @TempDir Path dir;

    /** Records calls; refuses names starting with "bad", fails for "down/...". */
    static class FakeControl implements RepoControl {
        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public Connected connect(String repo, Optional<AppConfig.TestSettings> test) {
            calls.add(
                    "connect " + repo + " " + test.map(AppConfig.TestSettings::image).orElse("-"));
            check(repo);
            return new Connected(repo, "main", List.of("requirements.txt"), true);
        }

        @Override
        public boolean scan(String repo) {
            calls.add("scan " + repo);
            check(repo);
            return true;
        }

        @Override
        public boolean disconnect(String repo) {
            calls.add("disconnect " + repo);
            return !repo.startsWith("me/config");
        }

        private static void check(String repo) {
            if (repo.startsWith("bad")) {
                throw new IllegalArgumentException("refused: " + repo);
            }
            if (repo.startsWith("down/")) {
                throw new ServiceException("GitHub's rate limit was reached", null);
            }
        }
    }

    private static String origin(DashboardServer s) {
        return "http://127.0.0.1:" + s.port();
    }

    private HttpResponse<String> post(DashboardServer s, String path, String body, String origin)
            throws Exception {
        HttpRequest.Builder b =
                HttpRequest.newBuilder(URI.create(origin(s) + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) {
            b.header("Origin", origin);
        }
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode repos(DashboardServer s) throws Exception {
        return JSON.readTree(
                http.send(
                                HttpRequest.newBuilder(URI.create(origin(s) + "/api/repos"))
                                        .build(),
                                HttpResponse.BodyHandlers.ofString())
                        .body());
    }

    private static DashboardServer start(Database db, RepoControl control) {
        return DashboardServer.start(
                db, new InetSocketAddress("127.0.0.1", 0), Optional.ofNullable(control));
    }

    private static void scan(Database db, String repo, String eventId, String... findings) {
        EventQueue q = new EventQueue(db);
        q.enqueue(new TelemetryRecord(eventId, EventType.PUSH, repo, Map.of(), Instant.now()));
        EventQueue.Lease lease = q.claim("w").orElseThrow();
        AuditStore audit = new AuditStore(db);
        for (String f : findings) {
            audit.append(
                    new AuditRecord(
                            Instant.now(),
                            eventId,
                            repo,
                            f,
                            "{\"package\":\"pyyaml\",\"version\":\"5.3\",\"severity\":\"HIGH\"}",
                            "hash",
                            List.of(1),
                            Optional.empty(),
                            ActionType.OPEN_FIX_PR,
                            Outcome.SUCCEEDED,
                            "fix: bumped https://github.com/" + repo + "/pull/7"));
        }
        q.complete(lease);
    }

    @Test
    void fr21_theRepositoriesViewShowsTheLatestScanOnly() throws Exception {
        try (Database db = Database.open(dir.resolve("v.db"), Clock.systemUTC());
                DashboardServer s = start(db, null)) {
            assertEquals(0, repos(s).path("repos").size());
            assertFalse(repos(s).path("canConnect").asBoolean(true));

            new WatchedRepos(db).add("me/new", Optional.empty());
            scan(db, "me/fixed", "e1", "f1");
            scan(db, "me/fixed", "e2");
            scan(db, "me/open", "e3", "f2");
            JsonNode list = repos(s).path("repos");
            assertEquals(3, list.size());

            JsonNode fixed = list.get(0);
            assertEquals("me/fixed", fixed.path("name").asText());
            assertTrue(fixed.path("scanned").asBoolean());
            assertFalse(fixed.path("watched").asBoolean(), "only in the history");
            assertEquals(0, fixed.path("problems").size(), "the latest scan found nothing");

            JsonNode fresh = list.get(1);
            assertEquals("me/new", fresh.path("name").asText());
            assertTrue(fresh.path("watched").asBoolean());
            assertEquals("dashboard", fresh.path("source").asText());
            assertFalse(fresh.path("scanned").asBoolean());

            JsonNode open = list.get(2).path("problems").get(0);
            assertEquals("pyyaml", open.path("package").asText());
            assertEquals("HIGH", open.path("severity").asText());
            assertEquals("https://github.com/me/open/pull/7", open.path("fixUrl").asText());
        }
    }

    @Test
    void fr22_eachRepositoryShowsItsLatestCodeCheckWithLinksToTheLines() throws Exception {
        try (Database db = Database.open(dir.resolve("code.db"), Clock.systemUTC());
                DashboardServer s = start(db, null)) {
            new WatchedRepos(db).add("me/app", Optional.empty());
            new WatchedRepos(db).add("me/down", Optional.empty());
            new WatchedRepos(db).add("me/new", Optional.empty());
            CodeScans code = new CodeScans(db);
            code.start("me/app", "0123abcd");
            code.finish(
                    "me/app",
                    List.of(
                            new CodeFinding(
                                    "python.lang.security.audit.eval-detected",
                                    "src/my app.py",
                                    7,
                                    Severity.HIGH,
                                    "Detected eval.",
                                    Optional.of("CWE-95"))));
            code.start("me/down", "0123abcd");
            code.fail("me/down", "Docker is not running, so the code was not checked.");
            JsonNode list = repos(s).path("repos");

            JsonNode app = list.get(0).path("code");
            assertEquals("done", app.path("status").asText());
            JsonNode f = app.path("findings").get(0);
            assertEquals("eval-detected", f.path("ruleName").asText());
            assertEquals("HIGH", f.path("severity").asText());
            assertEquals(
                    "https://github.com/me/app/blob/0123abcd/src/my%20app.py#L7",
                    f.path("url").asText());

            JsonNode down = list.get(1).path("code");
            assertEquals("failed", down.path("status").asText());
            assertTrue(down.path("error").asText().contains("Docker is not running"));

            assertTrue(list.get(2).path("code").isNull(), "never checked");
        }
    }

    @Test
    void fr18_thePageIsToldWhichAlertChannelsAreSetUp() throws Exception {
        try (Database db = Database.open(dir.resolve("ch.db"), Clock.systemUTC())) {
            try (DashboardServer s = start(db, null)) {
                assertTrue(repos(s).path("alertChannels").isNull(), "read-only: not known");
            }
            try (DashboardServer s = start(db, new FakeControl())) {
                assertEquals(0, repos(s).path("alertChannels").size(), "none set up");
            }
            RepoControl slack =
                    new FakeControl() {
                        @Override
                        public List<String> alertChannels() {
                            return List.of("SLACK");
                        }
                    };
            try (DashboardServer s = start(db, slack)) {
                assertEquals("SLACK", repos(s).path("alertChannels").get(0).asText());
            }
        }
    }

    @Test
    void history_theChecksListCanBeFilteredByProject() throws Exception {
        try (Database db = Database.open(dir.resolve("hist.db"), Clock.systemUTC());
                DashboardServer s = start(db, null)) {
            CheckLog log = new CheckLog(db);
            log.record("me/a", CheckLog.Kind.CODE, Optional.of("abc1234"), true, 2, "2 found");
            log.record("me/b", CheckLog.Kind.LIBRARY, Optional.empty(), true, 0, "clean");
            JsonNode all = get(s, "/api/checks");
            assertEquals(2, all.size());
            assertEquals("me/b", all.get(0).path("repo").asText(), "newest first");
            assertTrue(all.get(0).path("commit").isNull());
            JsonNode one = get(s, "/api/checks?repo=me/a");
            assertEquals(1, one.size());
            assertEquals("code", one.get(0).path("kind").asText());
            assertEquals(2, one.get(0).path("problems").asInt());
            assertEquals(
                    400,
                    http.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(origin(s) + "/api/checks?limit=x"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .statusCode());
        }
    }

    private JsonNode get(DashboardServer s, String path) throws Exception {
        return JSON.readTree(
                http.send(
                                HttpRequest.newBuilder(URI.create(origin(s) + path)).build(),
                                HttpResponse.BodyHandlers.ofString())
                        .body());
    }

    @Test
    void fr22_aLineLinkIsOnlyBuiltFromACommitIdAndASafePath() {
        CodeFinding f = new CodeFinding("r", "a.py", 1, Severity.LOW, "m", Optional.empty());
        assertEquals(
                Optional.of("https://github.com/me/x/blob/abcdef1/a.py#L1"),
                DashboardData.codeUrl("me/x", "abcdef1", f));
        assertEquals(Optional.empty(), DashboardData.codeUrl("me/x", "main/../../evil", f));
        assertEquals(Optional.empty(), DashboardData.codeUrl("me/x", "ABC", f));
    }

    @Test
    void fr21_onlyGitHubAddressesAtTheEndOfADetailBecomeLinks() {
        assertEquals(
                Optional.of("https://github.com/me/x/pull/1"),
                DashboardData.githubUrl("fix: ok https://github.com/me/x/pull/1"));
        assertEquals(Optional.empty(), DashboardData.githubUrl("ticket javascript:alert(1)"));
        assertEquals(Optional.empty(), DashboardData.githubUrl("see https://evil.example/x"));
        assertEquals(Optional.empty(), DashboardData.githubUrl("logged"));
    }

    @Test
    void fr21_changesNeedThePagesOwnOriginAndAJsonBody() throws Exception {
        FakeControl control = new FakeControl();
        try (Database db = Database.open(dir.resolve("g.db"), Clock.systemUTC());
                DashboardServer s = start(db, control)) {
            String body = "{\"repo\":\"me/demo\"}";
            assertEquals(403, post(s, "/api/repos/scan", body, null).statusCode());
            assertEquals(
                    403, post(s, "/api/repos/scan", body, "https://evil.example").statusCode());
            HttpResponse<String> plain =
                    http.send(
                            HttpRequest.newBuilder(URI.create(origin(s) + "/api/repos/scan"))
                                    .header("Origin", origin(s))
                                    .header("Content-Type", "text/plain")
                                    .POST(HttpRequest.BodyPublishers.ofString(body))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(415, plain.statusCode());
            String padded = "{\"repo\":\"me/demo\",\"x\":\"";
            String exact =
                    padded
                            + "a".repeat(DashboardServer.MAX_BODY_BYTES - padded.length() - 2)
                            + "\"}";
            assertEquals(DashboardServer.MAX_BODY_BYTES, exact.length());
            assertEquals(200, post(s, "/api/repos/scan", exact, origin(s)).statusCode());
            assertEquals(413, post(s, "/api/repos/scan", exact + " ", origin(s)).statusCode());
            assertEquals(
                    List.of("scan me/demo"), control.calls, "refused requests changed nothing");
            assertEquals(404, post(s, "/api/repos/other", body, origin(s)).statusCode());
            assertEquals(405, post(s, "/api/summary", body, origin(s)).statusCode());
        }
    }

    @Test
    void fr21_aReadOnlyDashboardRefusesChangesAndSaysHowToEnableThem() throws Exception {
        try (Database db = Database.open(dir.resolve("r.db"), Clock.systemUTC());
                DashboardServer s = start(db, null)) {
            HttpResponse<String> r =
                    post(s, "/api/repos/connect", "{\"repo\":\"me/demo\"}", origin(s));
            assertEquals(503, r.statusCode());
            assertTrue(JSON.readTree(r.body()).path("error").asText().contains("run --dashboard"));
        }
    }

    @Test
    void fr21_connectAcceptsPastedAddressesAndReportsWhatItFound() throws Exception {
        FakeControl control = new FakeControl();
        try (Database db = Database.open(dir.resolve("c.db"), Clock.systemUTC());
                DashboardServer s = start(db, control)) {
            HttpResponse<String> ok =
                    post(
                            s,
                            "/api/repos/connect",
                            "{\"repo\":\" https://github.com/Me/Demo.git/ \"}",
                            origin(s));
            assertEquals(200, ok.statusCode());
            JsonNode body = JSON.readTree(ok.body());
            assertEquals("Me/Demo", body.path("repo").asText());
            assertEquals("requirements.txt", body.path("manifests").get(0).asText());
            String withTests =
                    "{\"repo\":\"me/x\",\"test\":{\"image\":\"node:22\",\"install\":\"npm ci\","
                            + "\"run\":\"npm test\"}}";
            assertEquals(200, post(s, "/api/repos/connect", withTests, origin(s)).statusCode());
            assertEquals(List.of("connect Me/Demo -", "connect me/x node:22"), control.calls);

            for (String bad :
                    new String[] {
                        "{\"repo\":\"\"}",
                        "{\"repo\":\"me/demo; rm -rf\"}",
                        "{\"repo\":\"me/x\",\"test\":{\"image\":\"Bad Image\",\"install\":\"a\","
                                + "\"run\":\"b\"}}",
                        "{\"repo\":\"me/x\",\"test\":{\"image\":\"node:22\",\"install\":\"a\"}}",
                        "[1]",
                        "not json"
                    }) {
                HttpResponse<String> r = post(s, "/api/repos/connect", bad, origin(s));
                assertEquals(400, r.statusCode(), bad);
                assertFalse(JSON.readTree(r.body()).path("error").asText().isEmpty());
            }
            assertEquals(2, control.calls.size(), "invalid input never reaches the service");

            HttpResponse<String> refused =
                    post(s, "/api/repos/connect", "{\"repo\":\"bad/one\"}", origin(s));
            assertEquals(400, refused.statusCode());
            assertEquals("refused: bad/one", JSON.readTree(refused.body()).path("error").asText());
            assertEquals(
                    502,
                    post(s, "/api/repos/scan", "{\"repo\":\"down/one\"}", origin(s)).statusCode());
        }
    }

    @Test
    void fr21_disconnectExplainsWhyAConfigRepositoryStays() throws Exception {
        FakeControl control = new FakeControl();
        try (Database db = Database.open(dir.resolve("d.db"), Clock.systemUTC());
                DashboardServer s = start(db, control)) {
            assertEquals(
                    200,
                    post(s, "/api/repos/disconnect", "{\"repo\":\"me/dash\"}", origin(s))
                            .statusCode());
            HttpResponse<String> kept =
                    post(s, "/api/repos/disconnect", "{\"repo\":\"me/config\"}", origin(s));
            assertEquals(400, kept.statusCode());
            assertTrue(JSON.readTree(kept.body()).path("error").asText().contains("config.yaml"));
        }
    }

    @Test
    void fr21_typedNamesAreNormalised() {
        assertEquals("o/r", DashboardServer.repoName("o/r"));
        assertEquals("o/r", DashboardServer.repoName("github.com/o/r"));
        assertEquals("o/r", DashboardServer.repoName("https://github.com/o/r/tree/main/src"));
        assertEquals("o/r.js", DashboardServer.repoName("https://github.com/o/r.js.git"));
        assertThrows(IllegalArgumentException.class, () -> DashboardServer.repoName("o"));
        assertThrows(
                IllegalArgumentException.class, () -> DashboardServer.repoName("https://x.y/o/r"));
    }
}
