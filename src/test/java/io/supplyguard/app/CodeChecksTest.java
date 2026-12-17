package io.supplyguard.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.actions.Checkout;
import io.supplyguard.actions.TestResult;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.codescan.CodeScanException;
import io.supplyguard.codescan.CodeScanner;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.notifier.OutboxTest;
import io.supplyguard.store.CheckLog;
import io.supplyguard.store.CodeScans;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-24: checking each watched repository's own code. The scanner is a fake that reads the
 * checked-out files; GitHub is the mock, so nothing leaves the machine.
 *
 * <p>Partitions. When: first check of a repository, same commit again, new commit, Scan now.
 * Result: findings, none, scanner failure. Set-up: with and without a scanner.
 */
@Tag("blackbox")
class CodeChecksTest {
    private static final String POLICY = "IF severity >= LOW THEN log\n";
    @TempDir Path dir;

    private final OutboxTest.TestClock clock = new OutboxTest.TestClock();
    private final List<Path> scanned = new CopyOnWriteArrayList<>();
    private volatile boolean dockerDown;
    private volatile boolean advisoriesDown;
    private volatile CountDownLatch hang;

    /** Reports each line that calls yaml.load, the way a rule would. */
    private final CodeScanner fake =
            ws -> {
                scanned.add(ws);
                if (hang != null) {
                    hang.countDown();
                    try {
                        Thread.sleep(60_000);
                    } catch (InterruptedException e) {
                        throw new CodeScanException("The code check was stopped.");
                    }
                }
                if (dockerDown) {
                    throw new CodeScanException(
                            "Docker is not running, so the code was not checked.");
                }
                List<CodeFinding> out = new ArrayList<>();
                try {
                    List<String> lines = Files.readAllLines(ws.resolve("app.py"));
                    for (int i = 0; i < lines.size(); i++) {
                        if (lines.get(i).contains("yaml.load(")) {
                            out.add(
                                    new CodeFinding(
                                            "python.lang.security.deserialization.avoid-pyyaml-load",
                                            "app.py",
                                            i + 1,
                                            Severity.HIGH,
                                            "yaml.load can run code; use yaml.safe_load.",
                                            Optional.of("CWE-502")));
                        }
                    }
                } catch (java.io.IOException e) {
                    throw new CodeScanException("no app.py");
                }
                return out;
            };

    private Service service(Database db, MockGitHub gh, Optional<CodeScanner> code) {
        Checkout co =
                (repo, branch) -> {
                    Path ws = Files.createTempDirectory(dir, "ws");
                    for (var e : gh.files(repo, branch).entrySet()) {
                        Files.writeString(ws.resolve(e.getKey()), e.getValue());
                    }
                    return ws;
                };
        AppConfig config =
                new AppConfig(
                        List.of(),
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
                        new AdvisorySource() {
                            @Override
                            public List<Advisory> fetchChanges(Instant since) {
                                return List.of();
                            }

                            @Override
                            public List<Advisory> query(Collection<Dependency> dependencies) {
                                if (advisoriesDown) {
                                    throw new ServiceException("secret detail", null);
                                }
                                return List.of();
                            }
                        },
                        Optional.empty(),
                        co,
                        (ws, s) -> new TestResult(0, false, "ok", Duration.ofSeconds(1)),
                        Map.of(Channel.GITHUB, (c, m) -> {}),
                        dir.resolve("reports"),
                        code);
        return Service.start(config, db, POLICY, parts, clock);
    }

    private static MockGitHub world(String code) {
        MockGitHub gh = new MockGitHub();
        gh.addRepo("me/py", "main", Map.of("requirements.txt", "pyyaml==6.0.3\n", "app.py", code));
        return gh;
    }

    @Test
    void fr24_aConnectedRepositorysCodeIsCheckedOnceAndTheCloneIsDeleted() throws Exception {
        MockGitHub gh = world("import yaml\n\ncfg = yaml.load(s)\n");
        try (Database db = Database.open(dir.resolve("a.db"), clock);
                Service s = service(db, gh, Optional.of(fake))) {
            s.connect("me/py", Optional.empty());
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            CodeScans.Scan scan = new CodeScans(db).get("me/py").orElseThrow();
            assertEquals(CodeScans.Status.DONE, scan.status());
            assertEquals(1, scan.findings().size());
            assertEquals("app.py", scan.findings().get(0).path());
            assertEquals(3, scan.findings().get(0).line());
            assertFalse(Files.exists(scanned.get(0)), "the clone is deleted after the check");
            s.checkRepos();
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertEquals(1, scanned.size(), "the same commit is not checked twice");
        }
    }

    @Test
    void fr24_aNewCommitOrScanNowChecksTheCodeAgain() throws Exception {
        MockGitHub gh = world("import yaml\n\ncfg = yaml.load(s)\n");
        try (Database db = Database.open(dir.resolve("b.db"), clock);
                Service s = service(db, gh, Optional.of(fake))) {
            s.connect("me/py", Optional.empty());
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            gh.addRepo(
                    "me/py",
                    "main",
                    Map.of("requirements.txt", "pyyaml==6.0.3\n", "app.py", "x = 1\n"));
            s.checkRepos();
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertEquals(2, scanned.size(), "a new commit is checked");
            assertTrue(
                    new CodeScans(db).get("me/py").orElseThrow().findings().isEmpty(),
                    "the fixed code has no finding left");
            s.scanNow("me/py");
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertEquals(3, scanned.size(), "Scan now checks the code again");
        }
    }

    @Test
    void fr24_aFailedCheckTellsTheUserWhyAndWaitsForScanNow() throws Exception {
        MockGitHub gh = world("x = 1\n");
        dockerDown = true;
        try (Database db = Database.open(dir.resolve("c.db"), clock);
                Service s = service(db, gh, Optional.of(fake))) {
            s.connect("me/py", Optional.empty());
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            CodeScans.Scan scan = new CodeScans(db).get("me/py").orElseThrow();
            assertEquals(CodeScans.Status.FAILED, scan.status());
            assertTrue(scan.error().orElseThrow().contains("Docker is not running"));
            s.checkRepos();
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertEquals(1, scanned.size(), "a failure is not retried every two minutes");
            dockerDown = false;
            s.scanNow("me/py");
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertEquals(
                    CodeScans.Status.DONE, new CodeScans(db).get("me/py").orElseThrow().status());
        }
    }

    @Test
    void history_everyFinishedCheckIsListedEvenWhenItFoundNothing() throws Exception {
        MockGitHub gh = world("import yaml\n\ncfg = yaml.load(s)\n");
        try (Database db = Database.open(dir.resolve("h.db"), clock);
                Service s = service(db, gh, Optional.of(fake))) {
            s.connect("me/py", Optional.empty());
            assertTrue(s.awaitIdle(Duration.ofSeconds(30)));
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            List<CheckLog.Entry> checks = new CheckLog(db).recent(10, Optional.empty());
            assertEquals(2, checks.size(), "one library check and one code check");
            CheckLog.Entry library =
                    checks.stream()
                            .filter(c -> c.kind() == CheckLog.Kind.LIBRARY)
                            .findFirst()
                            .orElseThrow();
            assertEquals(0, library.problems(), "pyyaml 6.0.3 has no known hole");
            assertTrue(library.commit().isPresent());
            CheckLog.Entry code =
                    checks.stream()
                            .filter(c -> c.kind() == CheckLog.Kind.CODE)
                            .findFirst()
                            .orElseThrow();
            assertEquals(1, code.problems());
            assertTrue(code.detail().contains("1 risky place"));
            dockerDown = true;
            s.scanNow("me/py");
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            CheckLog.Entry failed =
                    new CheckLog(db)
                            .recent(10, Optional.empty()).stream()
                                    .filter(c -> c.kind() == CheckLog.Kind.CODE && !c.ok())
                                    .findFirst()
                                    .orElseThrow();
            assertTrue(failed.detail().contains("Docker is not running"));
        }
    }

    @Test
    void fr24_withoutAScannerNoCodeCheckIsMade() throws Exception {
        MockGitHub gh = world("import yaml\n\ncfg = yaml.load(s)\n");
        try (Database db = Database.open(dir.resolve("d.db"), clock);
                Service s = service(db, gh, Optional.empty())) {
            s.connect("me/py", Optional.empty());
            assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
            assertTrue(new CodeScans(db).all().isEmpty());
        }
    }

    @Test
    void bug14_aCheckInterruptedByAStopIsDoneAtTheNextStart() throws Exception {
        MockGitHub gh = world("import yaml\n\ncfg = yaml.load(s)\n");
        CountDownLatch started = new CountDownLatch(1);
        hang = started;
        try (Database db = Database.open(dir.resolve("i.db"), clock)) {
            try (Service s = service(db, gh, Optional.of(fake))) {
                s.connect("me/py", Optional.empty());
                assertTrue(started.await(30, TimeUnit.SECONDS));
            }
            hang = null;
            try (Service s = service(db, gh, Optional.of(fake))) {
                s.catchUp();
                assertTrue(s.awaitCodeChecks(Duration.ofSeconds(30)));
                CodeScans.Scan scan = new CodeScans(db).get("me/py").orElseThrow();
                assertEquals(CodeScans.Status.DONE, scan.status());
                assertEquals(1, scan.findings().size());
            }
        }
    }

    @Test
    void bug15_aLibraryCheckThatFailsIsListedInTheHistory() throws Exception {
        MockGitHub gh = world("x = 1\n");
        advisoriesDown = true;
        try (Database db = Database.open(dir.resolve("l.db"), clock);
                Service s = service(db, gh, Optional.empty())) {
            s.connect("me/py", Optional.empty());
            CheckLog log = new CheckLog(db);
            long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (log.recent(1, Optional.empty()).isEmpty() && System.nanoTime() < end) {
                Thread.sleep(20);
            }
            List<CheckLog.Entry> checks = log.recent(10, Optional.empty());
            assertEquals(1, checks.size(), "the failed check is listed");
            assertEquals(CheckLog.Kind.LIBRARY, checks.get(0).kind());
            assertFalse(checks.get(0).ok());
            assertFalse(checks.get(0).detail().contains("secret detail"));
        }
    }
}
