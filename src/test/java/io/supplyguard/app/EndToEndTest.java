package io.supplyguard.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.actions.Checkout;
import io.supplyguard.actions.TestResult;
import io.supplyguard.actions.TestRunner;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.llm.MockLlmClient;
import io.supplyguard.notifier.Message;
import io.supplyguard.notifier.OutboxTest;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T8.1 to T8.4 and T8.8, UC-1 to UC-5. The whole service runs with the GitHub mock, a fixed
 * advisory source, the mock model, scripted tests and recording notifiers; nothing leaves the
 * machine.
 *
 * <p>Partitions (one scenario per use case). event source: push, advisory feed, clock; finding:
 * high and reachable, medium and unknown, many low and medium; fix tests: pass, fail every version;
 * chat: up, down then up; policy: valid, invalid; repeats: same finding twice. Boundary: 200
 * dependencies (NFR-1).
 */
@Tag("blackbox")
class EndToEndTest {
    private static final String REPO = "me/demo";
    private static final String POLICY =
            "IF severity >= HIGH AND reachable == true THEN pr, alert(github), alert(slack)\n"
                    + "IF severity == MEDIUM AND reachable != false THEN ticket\n"
                    + "IF severity >= LOW THEN log\n";
    @TempDir Path dir;

    private static Advisory adv(
            String id,
            Ecosystem eco,
            String pkg,
            String range,
            List<String> fixed,
            Set<String> fns,
            double cvss) {
        return new Advisory(
                id,
                Set.of(),
                eco,
                pkg,
                List.of(range),
                fixed,
                fns,
                OptionalDouble.of(cvss),
                Optional.empty(),
                "summary of " + id,
                Instant.parse("2026-12-10T00:00:00Z"));
    }

    /** Serves a fixed list of advisories. */
    static final class Feed implements AdvisorySource {
        final List<Advisory> advisories = new CopyOnWriteArrayList<>();

        @Override
        public List<Advisory> fetchChanges(Instant since) {
            return advisories.stream().filter(a -> !a.updated().isBefore(since)).toList();
        }

        @Override
        public List<Advisory> query(Collection<Dependency> dependencies) {
            return List.copyOf(advisories);
        }
    }

    /** Passes or fails in order; passes when the script is used up. */
    static final class Tests implements TestRunner {
        final List<Boolean> script = new CopyOnWriteArrayList<>();

        @Override
        public TestResult run(Path ws, AppConfig.TestSettings s) {
            boolean pass = script.isEmpty() || script.remove(0);
            return new TestResult(
                    pass ? 0 : 1, false, pass ? "5 passed" : "1 failed", Duration.ofSeconds(2));
        }
    }

    private final List<String> delivered = new CopyOnWriteArrayList<>();
    private final OutboxTest.TestClock clock = new OutboxTest.TestClock();

    private List<String> alerts() {
        return delivered.stream().filter(d -> !d.contains(":report|")).toList();
    }

    private AppConfig config() {
        return new AppConfig(
                List.of(new AppConfig.Repo(REPO, Optional.empty())),
                15,
                2,
                new AppConfig.Llm("mock", "", 50, 5, ""),
                new AppConfig.Report(
                        LocalTime.of(9, 0), ZoneOffset.UTC, List.of("github", "slack")),
                new AppConfig.Alerts("me/alerts", List.of("omer")),
                "policies/default.policy",
                new AppConfig.Simulator(false, 1, 1));
    }

    private Service service(Database db, MockGitHub gh, Feed feed, Tests tests) {
        Checkout co =
                (repo, branch) -> {
                    Path ws = Files.createTempDirectory(dir, "ws");
                    for (var e : gh.files(repo, branch).entrySet()) {
                        Path p = ws.resolve(e.getKey());
                        Files.createDirectories(p.getParent());
                        Files.writeString(p, e.getValue());
                    }
                    return ws;
                };
        Service.Parts parts =
                new Service.Parts(
                        gh,
                        feed,
                        Optional.of(new MockLlmClient()),
                        co,
                        tests,
                        Map.of(
                                Channel.GITHUB, (c, m) -> delivered.add("github:" + m.dedupKey()),
                                Channel.SLACK, (c, m) -> delivered.add("slack:" + m.dedupKey())),
                        dir.resolve("reports"));
        return Service.start(config(), db, POLICY, parts, clock);
    }

    private static MockGitHub repo(String requirements) {
        MockGitHub gh = new MockGitHub();
        gh.addRepo(
                REPO,
                "main",
                Map.of(
                        "requirements.txt",
                        requirements,
                        "app/main.py",
                        "import yaml\n\ncfg = yaml.load(s)\n"));
        gh.addRepo("me/alerts", "main", Map.of());
        return gh;
    }

    private static TelemetryRecord push(MockGitHub gh) {
        return new TelemetryRecord(
                "p",
                EventType.PUSH,
                REPO,
                Map.of("sha", gh.branchHead(REPO, "main").orElseThrow()),
                Instant.now());
    }

    @Test
    void t81_uc1PushToPullRequestAndAlertsWithEveryStepAudited() throws Exception {
        MockGitHub gh = repo("pyyaml==5.3\n");
        Feed feed = new Feed();
        feed.advisories.add(
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Ecosystem.PYPI,
                        "pyyaml",
                        "<5.4",
                        List.of("5.4"),
                        Set.of("load"),
                        9.8));
        try (Database db = Database.open(dir.resolve("e.db"), clock);
                Service s = service(db, gh, feed, new Tests())) {
            assertTrue(s.enqueue(push(gh)));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            s.tick();
            List<AuditRecord> rows = new AuditStore(db).list(50);
            AuditRecord pr =
                    rows.stream()
                            .filter(r -> r.action() == ActionType.OPEN_FIX_PR)
                            .findFirst()
                            .orElseThrow();
            // 1 push received, 2 dependency parsed, 3 advisory matched, 4 reachability, 5 severity
            assertEquals("p", pr.eventId());
            assertTrue(
                    pr.inputJson().contains("\"package\":\"pyyaml\"")
                            && pr.inputJson().contains("\"version\":\"5.3\""));
            assertTrue(pr.findingId().contains("GHSA-aaaa-aaaa-aaaa"));
            assertTrue(pr.inputJson().contains("\"reachability\":\"REACHABLE\""));
            assertTrue(pr.inputJson().contains("\"severity\":\"CRITICAL\""));
            // 6 rule and policy, 7 tested pull request, 8 alerts
            assertEquals(List.of(1), pr.ruleLines());
            assertEquals(64, pr.policyHash().length());
            assertEquals(Outcome.SUCCEEDED, pr.outcome());
            assertTrue(pr.detail().contains("/pull/1"));
            assertEquals(
                    2,
                    rows.stream()
                            .filter(
                                    r ->
                                            r.action() == ActionType.SEND_ALERT
                                                    && r.outcome() == Outcome.SUCCEEDED)
                            .count());
            assertEquals(2, alerts().size());
            assertTrue(gh.pullRequests().get(0).body().contains("5 passed"));
        }
    }

    @Test
    void t83_sameFindingTwiceAlertsOnce() throws Exception {
        MockGitHub gh = repo("pyyaml==5.3\n");
        Feed feed = new Feed();
        feed.advisories.add(
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Ecosystem.PYPI,
                        "pyyaml",
                        "<5.4",
                        List.of("5.4"),
                        Set.of("load"),
                        9.8));
        try (Database db = Database.open(dir.resolve("f.db"), clock);
                Service s = service(db, gh, feed, new Tests())) {
            s.enqueue(push(gh));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            gh.addRepo(
                    REPO,
                    "main",
                    Map.of(
                            "requirements.txt",
                            "pyyaml==5.3\n",
                            "app/main.py",
                            "import yaml\nyaml.load(s)\n",
                            "x.txt",
                            "new commit"));
            s.enqueue(push(gh));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            s.tick();
            s.tick();
            assertEquals(2, alerts().size());
            assertEquals(1, gh.pullRequests().size());
        }
    }

    @Test
    void t82_uc2NewAdvisoryReachesTheRepository() throws Exception {
        MockGitHub gh = repo("requests==2.0.0\n");
        gh.addRepo(
                REPO,
                "main",
                Map.of(
                        "requirements.txt",
                        "requests==2.0.0\n",
                        "app/main.py",
                        "import requests\n"));
        Feed feed = new Feed();
        try (Database db = Database.open(dir.resolve("g.db"), clock);
                Service s = service(db, gh, feed, new Tests())) {
            s.catchUp();
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertEquals(0, new AuditStore(db).list(10).size());
            feed.advisories.add(
                    adv(
                            "GHSA-bbbb-bbbb-bbbb",
                            Ecosystem.PYPI,
                            "requests",
                            "<2.31.0",
                            List.of("2.31.0"),
                            Set.of(),
                            5.5));
            assertTrue(s.pollFeed().ok());
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            List<AuditRecord> rows = new AuditStore(db).list(10);
            assertEquals(ActionType.OPEN_TICKET, rows.get(0).action());
            assertEquals(1, gh.issues().size());
        }
    }

    @Test
    void t82_uc3FailedFixIsRetriedThenTicketedAndAlerted() throws Exception {
        MockGitHub gh = repo("pyyaml==5.3\n");
        Feed feed = new Feed();
        feed.advisories.add(
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Ecosystem.PYPI,
                        "pyyaml",
                        "<5.4",
                        List.of("5.4", "5.4.1"),
                        Set.of("load"),
                        9.8));
        Tests tests = new Tests();
        tests.script.addAll(List.of(false, false));
        try (Database db = Database.open(dir.resolve("h.db"), clock);
                Service s = service(db, gh, feed, tests)) {
            s.enqueue(push(gh));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            s.tick();
            AuditRecord fix =
                    new AuditStore(db)
                            .list(20).stream()
                                    .filter(r -> r.action() == ActionType.OPEN_FIX_PR)
                                    .findFirst()
                                    .orElseThrow();
            assertEquals(Outcome.FAILED, fix.outcome());
            assertTrue(fix.detail().contains("5.4") && fix.detail().contains("5.4.1"));
            assertTrue(gh.pullRequests().isEmpty());
            assertEquals(1, gh.issues().stream().filter(u -> u.contains(REPO + "/")).count());
            assertTrue(delivered.stream().anyMatch(d -> d.contains("Fix failed")));
        }
    }

    @Test
    void t82_uc4ReportAndUc5PolicyUpdate() throws Exception {
        MockGitHub gh = repo("pyyaml==5.3\n");
        Feed feed = new Feed();
        feed.advisories.add(
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Ecosystem.PYPI,
                        "pyyaml",
                        "<5.4",
                        List.of("5.4"),
                        Set.of("load"),
                        9.8));
        try (Database db = Database.open(dir.resolve("i.db"), clock);
                Service s = service(db, gh, feed, new Tests())) {
            assertFalse(s.reloadPolicy("IF severity >= THEN pr").activated());
            assertTrue(s.reloadPolicy("IF severity >= LOW THEN log\n").activated());
            s.enqueue(push(gh));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            List<AuditRecord> rows = new AuditStore(db).list(10);
            assertEquals(
                    List.of(ActionType.WRITE_LOG), rows.stream().map(AuditRecord::action).toList());
            assertTrue(gh.pullRequests().isEmpty());
            clock.now = clock.now.plus(Duration.ofDays(1));
            s.tick();
            assertTrue(Files.exists(dir.resolve("reports").resolve("2026-12-11.md")));
            assertTrue(delivered.stream().anyMatch(d -> d.startsWith("github:report|2026-12-11")));
            assertTrue(delivered.stream().anyMatch(d -> d.startsWith("slack:report|2026-12-11")));
        }
    }

    @Test
    void t84_chatOutageDoesNotStopThePipeline() throws Exception {
        MockGitHub gh = repo("pyyaml==5.3\n");
        Feed feed = new Feed();
        feed.advisories.add(
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Ecosystem.PYPI,
                        "pyyaml",
                        "<5.4",
                        List.of("5.4"),
                        Set.of("load"),
                        9.8));
        List<Message> slack = new ArrayList<>();
        boolean[] up = {false};
        Checkout co = (repo, branch) -> Files.createTempDirectory(dir, "ws");
        Service.Parts parts =
                new Service.Parts(
                        gh,
                        feed,
                        Optional.empty(),
                        co,
                        new Tests(),
                        Map.of(
                                Channel.GITHUB, (c, m) -> {},
                                Channel.SLACK,
                                        (c, m) -> {
                                            if (!up[0]) {
                                                throw new io.supplyguard.core.ServiceException(
                                                        "Slack down", null);
                                            }
                                            slack.add(m);
                                        }),
                        dir.resolve("reports"));
        try (Database db = Database.open(dir.resolve("j.db"), clock);
                Service s = Service.start(config(), db, POLICY, parts, clock)) {
            s.enqueue(push(gh));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            s.tick();
            assertTrue(slack.stream().noneMatch(m -> !m.dedupKey().startsWith("report|")));
            assertEquals(1, gh.pullRequests().size());
            up[0] = true;
            clock.now = clock.now.plus(Duration.ofMinutes(5));
            s.tick();
            assertEquals(
                    1, slack.stream().filter(m -> !m.dedupKey().startsWith("report|")).count());
        }
    }

    @Test
    void t88_twoHundredDependenciesDecideInUnderTwoMinutes() throws Exception {
        StringBuilder req = new StringBuilder();
        Feed feed = new Feed();
        for (int i = 0; i < 200; i++) {
            req.append("pkg").append(i).append("==1.0.0\n");
            feed.advisories.add(
                    adv(
                            "GHSA-" + String.format("%04d", i) + "-aaaa-aaaa",
                            Ecosystem.PYPI,
                            "pkg" + i,
                            "<1.1.0",
                            List.of("1.1.0"),
                            Set.of("run"),
                            i % 2 == 0 ? 5.0 : 3.0));
        }
        List<Long> millis = new ArrayList<>();
        for (int run = 0; run < 5; run++) {
            MockGitHub gh = repo(req.toString());
            try (Database db = Database.open(dir.resolve("t" + run + ".db"), clock);
                    Service s = service(db, gh, feed, new Tests())) {
                long start = System.nanoTime();
                s.enqueue(push(gh));
                assertTrue(s.awaitIdle(Duration.ofMinutes(2)));
                millis.add(Duration.ofNanos(System.nanoTime() - start).toMillis());
                assertEquals(
                        200,
                        new AuditStore(db)
                                .list(1000).stream().map(r -> r.findingId()).distinct().count(),
                        "every finding is decided");
            }
        }
        System.out.println("T8.8 decision times (ms) for 200 dependencies: " + millis);
        assertTrue(millis.stream().allMatch(m -> m < 120_000), millis.toString());
    }
}
