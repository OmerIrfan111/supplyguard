package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.notifier.OutboxTest;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The list of finished checks on the History page.
 *
 * <p>Partitions. record: library or code, ok with and without problems, failed, invalid counts,
 * long detail. recent: all or one repository, limit at its bounds. Rows: append-only.
 */
@Tag("blackbox")
class CheckLogTest {
    @TempDir Path dir;
    private final OutboxTest.TestClock clock = new OutboxTest.TestClock();

    @Test
    void history_checksAreListedNewestFirstAndCanBeFilteredByProject() {
        try (Database db = Database.open(dir.resolve("a.db"), clock)) {
            CheckLog log = new CheckLog(db);
            log.record("me/a", CheckLog.Kind.LIBRARY, Optional.of("abc1234"), true, 0, "clean");
            clock.now = clock.now.plusSeconds(1);
            log.record("me/b", CheckLog.Kind.CODE, Optional.empty(), true, 3, "3 found");
            clock.now = clock.now.plusSeconds(1);
            log.record("me/a", CheckLog.Kind.CODE, Optional.empty(), false, 0, "x".repeat(500));
            List<CheckLog.Entry> all = log.recent(10, Optional.empty());
            assertEquals(3, all.size());
            assertEquals("me/a", all.get(0).repo());
            assertFalse(all.get(0).ok());
            assertEquals(300, all.get(0).detail().length());
            assertEquals(CheckLog.Kind.CODE, all.get(1).kind());
            assertEquals(3, all.get(1).problems());
            assertEquals(Optional.of("abc1234"), all.get(2).commit());
            assertEquals(2, log.recent(10, Optional.of("me/a")).size());
            assertEquals(1, log.recent(1, Optional.empty()).size());
        }
    }

    @Test
    void history_invalidChecksAreRefusedAndRowsCannotBeChanged() throws SQLException {
        try (Database db = Database.open(dir.resolve("b.db"), clock)) {
            CheckLog log = new CheckLog(db);
            assertThrows(
                    IllegalArgumentException.class,
                    () -> log.record("me/a", CheckLog.Kind.CODE, Optional.empty(), true, -1, "x"));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> log.record("me/a", CheckLog.Kind.CODE, Optional.empty(), false, 2, "x"));
            assertThrows(
                    IllegalArgumentException.class,
                    () ->
                            log.record(
                                    "not a repo",
                                    CheckLog.Kind.CODE,
                                    Optional.empty(),
                                    true,
                                    0,
                                    "x"));
            assertThrows(IllegalArgumentException.class, () -> log.recent(0, Optional.empty()));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> log.recent(CheckLog.MAX_LIMIT + 1, Optional.empty()));
            log.record("me/a", CheckLog.Kind.LIBRARY, Optional.empty(), true, 0, "clean");
            RuntimeException changed =
                    assertThrows(
                            RuntimeException.class,
                            () ->
                                    db.locked(
                                            c -> {
                                                try (var s = c.createStatement()) {
                                                    return s.executeUpdate(
                                                            "UPDATE check_log SET problems=5");
                                                }
                                            }));
            assertTrue(
                    String.valueOf(changed.getMessage()).contains("append-only")
                            || String.valueOf(changed.getCause()).contains("append-only"));
        }
    }

    @Test
    void bug11_rowsCannotBeDeleted() {
        try (Database db = Database.open(dir.resolve("d.db"), clock)) {
            CheckLog log = new CheckLog(db);
            log.record("me/a", CheckLog.Kind.LIBRARY, Optional.empty(), true, 0, "clean");
            RuntimeException refused =
                    assertThrows(
                            RuntimeException.class,
                            () ->
                                    db.locked(
                                            c -> {
                                                try (var s = c.createStatement()) {
                                                    return s.executeUpdate("DELETE FROM check_log");
                                                }
                                            }));
            assertTrue(
                    String.valueOf(refused.getMessage()).contains("append-only")
                            || String.valueOf(refused.getCause()).contains("append-only"));
            assertEquals(1, log.recent(10, Optional.empty()).size());
        }
    }
}
