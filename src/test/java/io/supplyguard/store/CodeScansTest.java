package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.core.Severity;
import io.supplyguard.notifier.OutboxTest;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-22: the store of each repository's latest code check.
 *
 * <p>Partitions. start: first time, while running, after done, after a lost check. finish and fail:
 * running, not running. Texts: short, over the limit. Paths: inside, outside the repository.
 */
@Tag("blackbox")
class CodeScansTest {
    @TempDir Path dir;
    private final OutboxTest.TestClock clock = new OutboxTest.TestClock();

    private static CodeFinding finding(int line) {
        return new CodeFinding(
                "python.lang.security.audit.eval-detected",
                "app/main.py",
                line,
                Severity.MEDIUM,
                "Detected eval.",
                Optional.of("CWE-95"));
    }

    @Test
    void fr22_aCheckRunsThenStoresItsFindings() {
        try (Database db = Database.open(dir.resolve("a.db"), clock)) {
            CodeScans s = new CodeScans(db);
            assertTrue(s.get("me/app").isEmpty());
            assertTrue(s.start("me/app", "abc1234"));
            assertFalse(s.start("me/app", "abc1234"), "one check at a time per repository");
            assertEquals(CodeScans.Status.RUNNING, s.get("me/app").orElseThrow().status());
            s.finish("me/app", List.of(finding(3), finding(8)));
            CodeScans.Scan done = s.get("me/app").orElseThrow();
            assertEquals(CodeScans.Status.DONE, done.status());
            assertEquals(List.of(finding(3), finding(8)), done.findings());
            assertTrue(done.finishedAt().isPresent());
            assertEquals(1, s.all().size());
        }
    }

    @Test
    void fr22_aNewCheckReplacesTheOldFindingsAndAFailureKeepsItsReason() {
        try (Database db = Database.open(dir.resolve("b.db"), clock)) {
            CodeScans s = new CodeScans(db);
            s.start("me/app", "abc1234");
            s.finish("me/app", List.of(finding(3)));
            assertTrue(s.start("me/app", "def5678"));
            assertTrue(s.get("me/app").orElseThrow().findings().isEmpty());
            s.fail("me/app", "x".repeat(400));
            CodeScans.Scan failed = s.get("me/app").orElseThrow();
            assertEquals(CodeScans.Status.FAILED, failed.status());
            assertEquals(300, failed.error().orElseThrow().length());
            assertEquals("def5678", failed.head());
            s.finish("me/app", List.of(finding(1)));
            assertEquals(
                    CodeScans.Status.FAILED,
                    s.get("me/app").orElseThrow().status(),
                    "only a running check can finish");
        }
    }

    @Test
    void fr22_aLostCheckIsReplacedAfterHalfAnHour() {
        try (Database db = Database.open(dir.resolve("c.db"), clock)) {
            CodeScans s = new CodeScans(db);
            assertTrue(s.start("me/app", "abc1234"));
            clock.now = clock.now.plus(CodeScans.STALE).minusSeconds(1);
            assertFalse(s.start("me/app", "abc1234"));
            clock.now = clock.now.plusSeconds(2);
            assertTrue(s.start("me/app", "abc1234"), "a crash cannot block checks for ever");
        }
    }

    @Test
    void fr22_findingsStayInsideTheRepositoryAndTextsAreShortened() {
        for (String bad :
                new String[] {"../x.py", "/etc/passwd", "a//b.py", "C:/x.py", "a\\b.py", ""}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new CodeFinding("r", bad, 1, Severity.LOW, "m", Optional.empty()),
                    bad);
        }
        CodeFinding f =
                new CodeFinding(
                        "r",
                        "a.py",
                        1,
                        Severity.LOW,
                        "m".repeat(5_000),
                        Optional.of("c".repeat(900)));
        assertEquals(CodeFinding.MAX_MESSAGE, f.message().length());
        assertEquals(CodeFinding.MAX_SHORT, f.cwe().orElseThrow().length());
    }
}
