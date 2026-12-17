package io.supplyguard.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.ServiceException;
import io.supplyguard.notifier.Message;
import io.supplyguard.notifier.OutboxTest;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T8.5, T8.6, FR-18, UC-4. Partitions. timing: before the report time, after it, fired twice, days
 * missed, file cannot be written and then can; content: rows of the day only, rows of other days,
 * every action and outcome.
 */
@Tag("blackbox")
class DailyReportTest {
    private static final ZoneId KARACHI = ZoneId.of("Asia/Karachi");
    @TempDir Path dir;

    private static AuditRecord row(
            Instant t, String finding, ActionType a, Outcome o, String severity) {
        return new AuditRecord(
                t,
                "e",
                "me/demo",
                finding,
                "{\"severity\":\"" + severity + "\"}",
                "f".repeat(64),
                List.of(2),
                Optional.empty(),
                a,
                o,
                o == Outcome.SUCCEEDED && a == ActionType.OPEN_FIX_PR
                        ? "fix https://github.com/me/demo/pull/1"
                        : "x");
    }

    private static void fill(AuditStore audit) {
        Instant day = LocalDate.of(2026, 12, 10).atTime(12, 0).atZone(KARACHI).toInstant();
        audit.append(row(day, "F1", ActionType.OPEN_FIX_PR, Outcome.SUCCEEDED, "CRITICAL"));
        audit.append(row(day, "F1", ActionType.SEND_ALERT, Outcome.SUCCEEDED, "CRITICAL"));
        audit.append(row(day, "F2", ActionType.OPEN_TICKET, Outcome.SUCCEEDED, "MEDIUM"));
        audit.append(row(day, "F2", ActionType.OPEN_TICKET, Outcome.DUPLICATE, "MEDIUM"));
        audit.append(row(day, "F3", ActionType.OPEN_FIX_PR, Outcome.BLOCKED, "LOW"));
        audit.append(
                row(
                        day.minus(Duration.ofDays(1)),
                        "F9",
                        ActionType.WRITE_LOG,
                        Outcome.SUCCEEDED,
                        "LOW"));
        audit.append(
                row(
                        day.plus(Duration.ofDays(1)),
                        "F8",
                        ActionType.WRITE_LOG,
                        Outcome.SUCCEEDED,
                        "LOW"));
    }

    @Test
    void t86_totalsEqualTheDatabase() {
        OutboxTest.TestClock clock = new OutboxTest.TestClock();
        try (Database db = Database.open(dir.resolve("r.db"), clock)) {
            fill(new AuditStore(db));
            DailyReport r = DailyReport.build(db, LocalDate.of(2026, 12, 10), KARACHI);
            assertEquals(5, r.rows());
            assertEquals(1L, r.actions().get(ActionType.OPEN_FIX_PR).get(Outcome.SUCCEEDED));
            assertEquals(1L, r.actions().get(ActionType.OPEN_FIX_PR).get(Outcome.BLOCKED));
            assertEquals(1L, r.actions().get(ActionType.OPEN_TICKET).get(Outcome.DUPLICATE));
            assertEquals(3, r.findings());
            assertEquals(1L, r.findingsBySeverity().get("CRITICAL"));
            assertEquals(List.of("https://github.com/me/demo/pull/1"), r.pullRequests());
            String md = r.markdown();
            assertTrue(
                    md.contains("2026-12-10")
                            && md.contains("OPEN_FIX_PR")
                            && md.contains("pull/1"));
            long sum =
                    r.actions().values().stream()
                            .flatMap(m -> m.values().stream())
                            .mapToLong(Long::longValue)
                            .sum();
            assertEquals(r.rows(), sum);
        }
    }

    @Test
    void t85_oneReportPerDateEvenIfFiredTwiceOrMissed() throws Exception {
        OutboxTest.TestClock clock = new OutboxTest.TestClock();
        List<Message> sent = new ArrayList<>();
        List<Channel> channels = new ArrayList<>();
        try (Database db = Database.open(dir.resolve("s.db"), clock)) {
            fill(new AuditStore(db));
            AppConfig.Report settings =
                    new AppConfig.Report(LocalTime.of(9, 0), KARACHI, List.of("github", "slack"));
            ReportScheduler s =
                    new ReportScheduler(
                            db,
                            (c, m) -> {
                                channels.add(c);
                                sent.add(m);
                            },
                            dir.resolve("reports"),
                            settings,
                            clock);
            clock.now = LocalDate.of(2026, 12, 10).atTime(8, 0).atZone(KARACHI).toInstant();
            assertEquals(List.of(), s.runDue());
            clock.now = LocalDate.of(2026, 12, 10).atTime(9, 5).atZone(KARACHI).toInstant();
            assertEquals(List.of(LocalDate.of(2026, 12, 9)), s.runDue());
            assertEquals(List.of(), s.runDue());
            assertEquals(2, sent.size());
            assertEquals(List.of(Channel.GITHUB, Channel.SLACK), channels);
            clock.now = LocalDate.of(2026, 12, 13).atTime(10, 0).atZone(KARACHI).toInstant();
            assertEquals(
                    List.of(
                            LocalDate.of(2026, 12, 10),
                            LocalDate.of(2026, 12, 11),
                            LocalDate.of(2026, 12, 12)),
                    s.runDue());
            assertTrue(
                    Files.readString(dir.resolve("reports").resolve("2026-12-10.md"))
                            .contains("OPEN_FIX_PR"));
            assertEquals(8, sent.size());
            assertEquals(8, sent.stream().map(Message::dedupKey).distinct().count());
        }
    }

    @Test
    void bug7_aReportThatFailsIsMadeOnTheNextCall() throws Exception {
        OutboxTest.TestClock clock = new OutboxTest.TestClock();
        clock.now = LocalDate.of(2026, 12, 10).atTime(9, 5).atZone(KARACHI).toInstant();
        LocalDate due = LocalDate.of(2026, 12, 9);
        Path reports = dir.resolve("blocked");
        Files.writeString(reports, "a file where the report folder should be");
        List<Message> sent = new ArrayList<>();
        try (Database db = Database.open(dir.resolve("b7.db"), clock)) {
            ReportScheduler s =
                    new ReportScheduler(
                            db,
                            (c, m) -> sent.add(m),
                            reports,
                            new AppConfig.Report(LocalTime.of(9, 0), KARACHI, List.of("github")),
                            clock);
            assertThrows(ServiceException.class, s::runDue);
            assertEquals(0, sent.size());
            Files.delete(reports);
            assertEquals(List.of(due), s.runDue());
            assertEquals(1, sent.size());
            assertEquals(List.of(), s.runDue(), "still one report per date");
        }
    }
}
