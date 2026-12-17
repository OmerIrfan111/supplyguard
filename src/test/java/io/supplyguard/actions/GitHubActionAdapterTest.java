package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.agent.CommandExecutor;
import io.supplyguard.core.ActionResult;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.OpenTicket;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.SendAlert;
import io.supplyguard.core.Severity;
import io.supplyguard.core.WriteLog;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.notifier.Message;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T7.5, T7.7, FR-15, FR-16, FR-17. Partitions. command: fix PR (passes, all versions fail), ticket
 * (first, again, again after a crash), alert, log.
 */
@Tag("blackbox")
class GitHubActionAdapterTest {
    private static final String REPO = "me/demo";
    @TempDir Path dir;

    private static Finding finding(Severity severity) {
        return new Finding(
                REPO + "|GHSA-aaaa-bbbb-cccc|requests@2.0.0",
                REPO,
                "GHSA-aaaa-bbbb-cccc",
                new Dependency(Ecosystem.PYPI, "requests", "2.0.0", true, Optional.empty()),
                Reachability.UNKNOWN,
                severity,
                OptionalDouble.of(5.5),
                Optional.of("2.31.0"),
                List.of());
    }

    private MockGitHub repo() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo(REPO, "main", Map.of("requirements.txt", "requests==2.0.0\n"));
        return gh;
    }

    private GitHubActionAdapter adapter(MockGitHub gh, boolean testsPass, List<Message> alerts) {
        Checkout co =
                (repo, branch) -> {
                    Path ws = Files.createTempDirectory(dir, "ws");
                    for (var e : gh.files(repo, branch).entrySet()) {
                        Files.writeString(ws.resolve(e.getKey()), e.getValue());
                    }
                    return ws;
                };
        TestRunner tests =
                (Path ws, AppConfig.TestSettings s) ->
                        new TestResult(
                                testsPass ? 0 : 1,
                                false,
                                testsPass ? "ok" : "failed",
                                Duration.ofSeconds(1));
        FixPrFlow flow = new FixPrFlow(gh, co, tests, r -> Optional.empty());
        return new GitHubActionAdapter(
                gh,
                flow,
                (channel, message) -> alerts.add(message),
                f -> List.of("2.31.0", "2.32.0"),
                List.of(Channel.GITHUB));
    }

    private static Decision decision(Finding f, io.supplyguard.core.Command... commands) {
        return new Decision(f.id(), List.of(commands), List.of(2), "e".repeat(64));
    }

    @Test
    void t77_mediumFindingProcessedTwiceGivesOneIssue() {
        MockGitHub gh = repo();
        List<Message> alerts = new ArrayList<>();
        GitHubActionAdapter a = adapter(gh, true, alerts);
        Finding f = finding(Severity.MEDIUM);
        Decision d = decision(f, new OpenTicket(f.id()));
        try (Database db = Database.open(dir.resolve("t.db"), Clock.systemUTC())) {
            CommandExecutor exec =
                    new CommandExecutor(
                            new ActionLedger(db), new AuditStore(db), a, Clock.systemUTC());
            exec.execute(d, f, "e1");
            List<ActionResult> again = exec.execute(d, f, "e2");
            assertEquals(Outcome.DUPLICATE, again.get(0).outcome());
        }
        ActionResult afterCrash = a.perform(new OpenTicket(f.id()), f, d);
        assertEquals(1, gh.issues().size());
        assertEquals(gh.issues().get(0), afterCrash.url().orElseThrow());
        assertTrue(gh.issueBody(gh.issues().get(0)).contains("requests"));
    }

    @Test
    void t75_failedFixOpensTicketAndAlerts() {
        MockGitHub gh = repo();
        List<Message> alerts = new ArrayList<>();
        Finding f = finding(Severity.CRITICAL);
        ActionResult r =
                adapter(gh, false, alerts)
                        .perform(new OpenFixPr(f.id()), f, decision(f, new OpenFixPr(f.id())));
        assertEquals(Outcome.FAILED, r.outcome());
        assertTrue(gh.pullRequests().isEmpty());
        assertEquals(1, gh.issues().size());
        assertEquals(1, alerts.size());
        assertTrue(
                alerts.get(0).body().contains("2.31.0") && alerts.get(0).body().contains("2.32.0"));
    }

    @Test
    void fr15_passingFixSucceedsWithLink() {
        MockGitHub gh = repo();
        Finding f = finding(Severity.CRITICAL);
        ActionResult r =
                adapter(gh, true, new ArrayList<>())
                        .perform(new OpenFixPr(f.id()), f, decision(f, new OpenFixPr(f.id())));
        assertEquals(Outcome.SUCCEEDED, r.outcome());
        assertTrue(r.url().orElseThrow().contains("/pull/"));
    }

    @Test
    void fr17_alertsAndLogsSucceed() {
        MockGitHub gh = repo();
        List<Message> alerts = new ArrayList<>();
        GitHubActionAdapter a = adapter(gh, true, alerts);
        Finding f = finding(Severity.HIGH);
        Decision d = decision(f, new SendAlert(f.id(), Channel.SLACK), new WriteLog(f.id()));
        assertEquals(
                Outcome.SUCCEEDED, a.perform(new SendAlert(f.id(), Channel.SLACK), f, d).outcome());
        assertEquals(Outcome.SUCCEEDED, a.perform(new WriteLog(f.id()), f, d).outcome());
        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0).body().contains("rule"));
    }

    @Test
    void bug17_anAlertIsRecordedAsWaitingForDeliveryNotAsSent() {
        Finding f = finding(Severity.HIGH);
        SendAlert alert = new SendAlert(f.id(), Channel.SLACK);
        ActionResult r =
                adapter(repo(), true, new ArrayList<>()).perform(alert, f, decision(f, alert));
        assertEquals("alert stored for delivery to SLACK", r.detail());
    }
}
