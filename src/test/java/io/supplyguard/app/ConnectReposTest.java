package io.supplyguard.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.actions.Checkout;
import io.supplyguard.actions.DockerTestRunner;
import io.supplyguard.actions.TestResult;
import io.supplyguard.actions.TestRunner;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.ServiceException;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.llm.MockLlmClient;
import io.supplyguard.notifier.OutboxTest;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.WatchedRepos;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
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
 * FR-23, UC-6: connecting repositories from the dashboard, and finding new commits without a
 * webhook. The service runs with the GitHub mock; nothing leaves the machine.
 *
 * <p>Partitions. connect: Python repository, npm repository, with and without test settings,
 * invalid name, repository GitHub does not show, no dependency file, already watched (config and
 * dashboard); checkRepos: first check, no new commit, new commit, commit that cannot be queued,
 * unreadable repository; scanNow: watched, unwatched, same commit twice; disconnect: dashboard
 * repository, config repository.
 */
@Tag("blackbox")
class ConnectReposTest {
    private static final String CONFIG_REPO = "me/demo";
    private static final String POLICY =
            "IF severity >= HIGH AND reachable == true THEN pr\nIF severity >= LOW THEN log\n";
    @TempDir Path dir;

    private final OutboxTest.TestClock clock = new OutboxTest.TestClock();
    private final List<AppConfig.TestSettings> testsRun = new CopyOnWriteArrayList<>();
    private final EndToEndTest.Feed feed = new EndToEndTest.Feed();

    private Service service(Database db, MockGitHub gh) {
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
        TestRunner tests =
                (ws, settings) -> {
                    testsRun.add(settings);
                    return new TestResult(0, false, "1 passed", Duration.ofSeconds(1));
                };
        AppConfig config =
                new AppConfig(
                        List.of(new AppConfig.Repo(CONFIG_REPO, Optional.empty())),
                        15,
                        2,
                        new AppConfig.Llm("mock", "", 50, 5, ""),
                        new AppConfig.Report(LocalTime.of(9, 0), ZoneOffset.UTC, List.of("github")),
                        new AppConfig.Alerts("me/alerts", List.of()),
                        "policies/default.policy",
                        new AppConfig.Simulator(false, 1, 1));
        Service.Parts parts =
                new Service.Parts(
                        gh,
                        feed,
                        Optional.of(new MockLlmClient()),
                        co,
                        tests,
                        Map.of(Channel.GITHUB, (c, m) -> {}),
                        dir.resolve("reports"));
        return Service.start(config, db, POLICY, parts, clock);
    }

    private static MockGitHub world() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo(CONFIG_REPO, "main", Map.of("requirements.txt", "requests==2.31.0\n"));
        gh.addRepo(
                "me/py",
                "main",
                Map.of(
                        "requirements.txt",
                        "pyyaml==5.3\n",
                        "app.py",
                        "import yaml\n\ncfg = yaml.load(s)\n"));
        gh.addRepo("me/web", "trunk", Map.of("package.json", "{\"name\":\"web\"}"));
        gh.addRepo("me/docs", "main", Map.of("README.md", "# docs\n"));
        return gh;
    }

    private void addYamlAdvisory() {
        feed.advisories.add(
                new Advisory(
                        "GHSA-aaaa-aaaa-aaaa",
                        Set.of(),
                        Ecosystem.PYPI,
                        "pyyaml",
                        List.of("<5.4"),
                        List.of("5.4"),
                        Set.of("load"),
                        OptionalDouble.of(9.8),
                        Optional.empty(),
                        "unsafe load",
                        Instant.parse("2026-12-10T00:00:00Z")));
    }

    @Test
    void uc6_aConnectedRepositoryIsScannedAndGetsAFixWithTheUsualTests() throws Exception {
        MockGitHub gh = world();
        addYamlAdvisory();
        try (Database db = Database.open(dir.resolve("c.db"), clock);
                Service s = service(db, gh)) {
            Service.Connected c = s.connect("me/py", Optional.empty());
            assertEquals("main", c.defaultBranch());
            assertEquals(List.of("requirements.txt"), c.manifests());
            assertTrue(c.queued(), "the first scan starts at once");
            assertTrue(s.watches("me/py"));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertEquals(1, gh.pullRequests().size(), "a fix is proposed for the new repository");
            assertEquals("me/py", gh.pullRequests().get(0).repo());
            assertEquals(DockerTestRunner.defaults(Ecosystem.PYPI), testsRun.get(0));
        }
    }

    @Test
    void bug10_whatTheUsualPythonTestsInstallIsStillThereForTheTestRun() {
        // Installing and testing run in two containers that share only the workspace.
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("p.db"), clock);
                Service s = service(db, gh)) {
            assertEquals(
                    DockerTestRunner.defaults(Ecosystem.PYPI),
                    s.connect("me/py", Optional.empty()).test().orElseThrow());
        }
    }

    @Test
    void uc6_anNpmRepositoryGetsNodeTestsUnlessTestsAreGiven() {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("n.db"), clock);
                Service s = service(db, gh)) {
            Service.Connected c = s.connect("me/web", Optional.empty());
            assertEquals("trunk", c.defaultBranch());
            assertEquals(List.of("package.json"), c.manifests());
            assertEquals(DockerTestRunner.NODE_IMAGE, c.test().orElseThrow().image());
            s.disconnect("me/web");
            AppConfig.TestSettings own = new AppConfig.TestSettings("node:20", "npm ci", "npm t");
            assertEquals(Optional.of(own), s.connect("me/web", Optional.of(own)).test());
            assertEquals(Optional.of(own), new WatchedRepos(db).get("me/web").orElseThrow().test());
        }
    }

    @Test
    void uc6_repositoriesThatCannotBeWatchedAreRefusedWithAReason() {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("r.db"), clock);
                Service s = service(db, gh)) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> s.connect("not a repo", Optional.empty()));
            IllegalArgumentException hidden =
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> s.connect("me/private", Optional.empty()));
            assertTrue(hidden.getMessage().contains("cannot open me/private"));
            IllegalArgumentException docs =
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> s.connect("me/docs", Optional.empty()));
            assertTrue(docs.getMessage().contains("requirements.txt or package.json"));
            IllegalArgumentException twice =
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> s.connect(CONFIG_REPO, Optional.empty()));
            assertTrue(twice.getMessage().contains("already watched"));
            assertEquals(
                    List.of(CONFIG_REPO),
                    new WatchedRepos(db).list().stream().map(WatchedRepos.Watched::name).toList(),
                    "a refused repository is not stored");
        }
    }

    @Test
    void fr23_checkReposQueuesARepositoryOncePerNewCommit() throws Exception {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("k.db"), clock);
                Service s = service(db, gh)) {
            assertEquals(1, s.checkRepos(), "first check: the config repository is new");
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertEquals(0, s.checkRepos(), "no new commit, nothing queued");
            gh.addRepo(CONFIG_REPO, "main", Map.of("requirements.txt", "requests==2.32.0\n"));
            assertEquals(1, s.checkRepos(), "a new commit is noticed without a webhook");
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertEquals(2, new EventQueue(db).count(EventQueue.Status.DONE));
        }
    }

    @Test
    void fr23_anUnreadableRepositoryRecordsWhyAndKeepsItsLastCommit() {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("u.db"), clock);
                Service s = service(db, gh)) {
            s.connect("me/py", Optional.empty());
            s.checkRepos();
            WatchedRepos repos = new WatchedRepos(db);
            String head = repos.get("me/py").orElseThrow().lastHead().orElseThrow();
            new WatchedRepos(db).add("me/gone", Optional.empty());
            assertEquals(0, s.checkRepos());
            WatchedRepos.Watched gone = repos.get("me/gone").orElseThrow();
            assertTrue(gone.lastError().orElseThrow().contains("cannot open me/gone"));
            assertEquals(Optional.of(head), repos.get("me/py").orElseThrow().lastHead());
        }
    }

    @Test
    void fr23_scanNowQueuesAFreshScanEvenOfTheSameCommit() throws Exception {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("s.db"), clock);
                Service s = service(db, gh)) {
            s.checkRepos();
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertTrue(s.scanNow(CONFIG_REPO));
            clock.now = clock.now.plusSeconds(1);
            assertTrue(s.scanNow(CONFIG_REPO));
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertEquals(3, new EventQueue(db).count(EventQueue.Status.DONE));
            assertThrows(IllegalArgumentException.class, () -> s.scanNow("me/web"));
        }
    }

    @Test
    void fr23_aRefusedTokenIsNamedAsTheCause() {
        String bad =
                Service.readError(
                        "me/x",
                        new io.supplyguard.core.ServiceException(
                                "GitHub returned status 401", null));
        assertTrue(bad.contains("refused the token"), bad);
        String hidden =
                Service.readError(
                        "me/x",
                        new io.supplyguard.core.ServiceException(
                                "GitHub returned status 404", null));
        assertTrue(hidden.contains("cannot open me/x"), hidden);
    }

    @Test
    void fr23_onlyDashboardRepositoriesCanBeDisconnected() {
        MockGitHub gh = world();
        try (Database db = Database.open(dir.resolve("d.db"), clock);
                Service s = service(db, gh)) {
            s.connect("me/web", Optional.empty());
            assertTrue(s.disconnect("me/web"));
            assertFalse(s.watches("me/web"));
            assertFalse(s.disconnect(CONFIG_REPO), "config.yaml decides about this one");
            assertTrue(s.watches(CONFIG_REPO));
        }
    }

    @Test
    void bug8_aCommitThatCouldNotBeQueuedIsQueuedAtTheNextCheck() throws Exception {
        MockGitHub gh = world();
        Path file = dir.resolve("b8.db");
        try (Database db = Database.open(file, clock);
                Service s = service(db, gh)) {
            refuseEvents(file, true);
            assertThrows(ServiceException.class, s::checkRepos);
            assertEquals(
                    Optional.empty(),
                    new WatchedRepos(db).get(CONFIG_REPO).orElseThrow().lastHead(),
                    "a commit that was not queued is not recorded as seen");
            refuseEvents(file, false);
            assertEquals(1, s.checkRepos(), "the commit is not lost");
        }
    }

    /** Makes storing an event fail, as a full disk or a crash at that moment would. */
    private static void refuseEvents(Path file, boolean refuse) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file);
                Statement st = c.createStatement()) {
            st.execute(
                    refuse
                            ? "CREATE TRIGGER refuse BEFORE INSERT ON events"
                                    + " BEGIN SELECT RAISE(ABORT, 'refused'); END"
                            : "DROP TRIGGER refuse");
        }
    }
}
