package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Partitions. enqueue: new key, repeated key; claim: empty queue, one event, two events of one
 * repository, events of two repositories, expired lease, event in back-off; ending: complete, fail
 * below the limit, fail at the limit, wrong owner; restart: clean, with an unfinished event; key:
 * push, pull request, advisory, missing attributes; size: a few rows, a large table with nothing
 * claimable (BUG-4), a long history behind one waiting event (BUG-5). Boundary values: lease 5
 * minutes (4:59 and 5:01), 5th failed attempt, back-off 2 seconds.
 */
@Tag("blackbox")
class EventQueueTest {
    private static final Instant T0 = Instant.parse("2026-12-11T10:00:00Z");
    @TempDir Path dir;
    private MutableClock clock;
    private Database db;
    private EventQueue queue;

    @BeforeEach
    void open() {
        clock = new MutableClock(T0);
        db = Database.open(dir.resolve("sg.db"), clock);
        queue = new EventQueue(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    private static TelemetryRecord push(String id, String repo, String sha) {
        return new TelemetryRecord(id, EventType.PUSH, repo, Map.of("sha", sha), T0);
    }

    @Test
    void t34_sameKeyTwiceStoresOneRowAndReportsTheDuplicate() {
        assertTrue(queue.enqueue(push("a", "me/x", "abc")));
        assertFalse(queue.enqueue(push("b", "me/x", "abc")));
        assertTrue(queue.enqueue(push("c", "me/x", "def")));
        assertEquals(2, queue.count(EventQueue.Status.QUEUED));
    }

    @Test
    void t34_aStoredEventIsKnownUnderItsKeyAndOthersAreNot() {
        assertFalse(queue.knows(push("a", "me/x", "abc")));
        queue.enqueue(push("a", "me/x", "abc"));
        assertTrue(queue.knows(push("another id", "me/x", "abc")));
        assertFalse(queue.knows(push("a", "me/x", "def")));
        queue.complete(queue.claim("w1").orElseThrow());
        assertTrue(queue.knows(push("a", "me/x", "abc")));
    }

    @Test
    void fr4_dedupKeysFollowTheEventKind() {
        assertEquals("me/x|push|abc", EventQueue.dedupKey(push("a", "me/x", "abc")));
        assertEquals(
                "me/x|pr|7|abc",
                EventQueue.dedupKey(
                        new TelemetryRecord(
                                "p",
                                EventType.PULL_REQUEST,
                                "me/x",
                                Map.of("number", "7", "sha", "abc"),
                                T0)));
        assertEquals(
                "me/x|advisory|GHSA-1|lodash|4.0.0|h1",
                EventQueue.dedupKey(
                        new TelemetryRecord(
                                "v",
                                EventType.ADVISORY,
                                "me/x",
                                Map.of(
                                        "advisory",
                                        "GHSA-1",
                                        "package",
                                        "lodash",
                                        "version",
                                        "4.0.0",
                                        "hash",
                                        "h1"),
                                T0)));
        assertEquals(
                "me/x|push|id9",
                EventQueue.dedupKey(
                        new TelemetryRecord("id9", EventType.PUSH, "me/x", Map.of(), T0)));
    }

    @Test
    void fr3_claimOnEmptyQueueGivesNothing() {
        assertEquals(Optional.empty(), queue.claim("w1"));
    }

    @Test
    void fr3_claimGivesTheStoredRecordAndALeaseOfFiveMinutes() {
        TelemetryRecord r = push("a", "me/x", "abc");
        queue.enqueue(r);
        EventQueue.Lease lease = queue.claim("w1").orElseThrow();
        assertEquals(r, lease.record());
        assertEquals("w1", lease.owner());
        assertEquals(T0.plus(Duration.ofMinutes(5)), lease.until());
        assertEquals(1, queue.count(EventQueue.Status.LEASED));
    }

    @Test
    void t53_oneRepositoryIsNeverClaimedTwiceAndOrderIsKept() {
        queue.enqueue(push("a", "me/x", "1"));
        queue.enqueue(push("b", "me/x", "2"));
        queue.enqueue(push("c", "me/y", "3"));
        EventQueue.Lease first = queue.claim("w1").orElseThrow();
        assertEquals("a", first.record().id());
        EventQueue.Lease other = queue.claim("w2").orElseThrow();
        assertEquals("c", other.record().id());
        assertEquals(Optional.empty(), queue.claim("w3"));
        queue.complete(first);
        assertEquals("b", queue.claim("w3").orElseThrow().record().id());
    }

    @Test
    void nfr2_expiredLeaseIsReclaimedAndRenewalKeepsIt() {
        queue.enqueue(push("a", "me/x", "1"));
        EventQueue.Lease lease = queue.claim("w1").orElseThrow();
        clock.advance(Duration.ofSeconds(299));
        assertEquals(Optional.empty(), queue.claim("w2"));
        queue.renew(lease);
        clock.advance(Duration.ofSeconds(2));
        assertEquals(Optional.empty(), queue.claim("w2"));
        clock.advance(Duration.ofMinutes(5));
        EventQueue.Lease taken = queue.claim("w2").orElseThrow();
        assertEquals("a", taken.record().id());
        assertEquals("w2", taken.owner());
    }

    @Test
    void t35_unfinishedEventIsReclaimedAfterARestart() {
        queue.enqueue(push("a", "me/x", "1"));
        queue.enqueue(push("b", "me/y", "2"));
        queue.claim("w1").orElseThrow();
        db.close();
        clock.advance(Duration.ofMinutes(6));
        db = Database.open(dir.resolve("sg.db"), clock);
        queue = new EventQueue(db);
        assertEquals(
                2, queue.count(EventQueue.Status.QUEUED) + queue.count(EventQueue.Status.LEASED));
        assertEquals("a", queue.claim("w9").orElseThrow().record().id());
        assertEquals("b", queue.claim("w9").orElseThrow().record().id());
    }

    @Test
    void fr22_failureWaitsForBackoffAndTheFifthFailureKillsTheEvent() {
        queue.enqueue(push("a", "me/x", "1"));
        EventQueue.Lease lease = queue.claim("w1").orElseThrow();
        assertFalse(queue.fail(lease, "boom"));
        assertEquals(Optional.empty(), queue.claim("w1"));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(Optional.empty(), queue.claim("w1"));
        clock.advance(Duration.ofSeconds(2));
        for (int attempt = 2; attempt <= 4; attempt++) {
            lease = queue.claim("w1").orElseThrow();
            assertFalse(queue.fail(lease, "boom"));
            clock.advance(Duration.ofMinutes(10));
        }
        lease = queue.claim("w1").orElseThrow();
        assertTrue(queue.fail(lease, "boom"));
        assertEquals(1, queue.count(EventQueue.Status.DEAD));
        clock.advance(Duration.ofMinutes(10));
        assertEquals(Optional.empty(), queue.claim("w1"));
    }

    @Test
    void fr22_leaseOfAnotherOwnerOrAFinishedEventIsRefused() {
        queue.enqueue(push("a", "me/x", "1"));
        EventQueue.Lease lease = queue.claim("w1").orElseThrow();
        EventQueue.Lease forged =
                new EventQueue.Lease(lease.eventId(), lease.record(), "w2", lease.until());
        assertThrows(IllegalStateException.class, () -> queue.complete(forged));
        queue.complete(lease);
        assertThrows(IllegalStateException.class, () -> queue.complete(lease));
        assertThrows(IllegalStateException.class, () -> queue.renew(lease));
        assertThrows(IllegalStateException.class, () -> queue.fail(lease, "late"));
        assertEquals(1, queue.count(EventQueue.Status.DONE));
    }

    /**
     * BUG-4 (found by the soak test, T8.10). Every repository's oldest open event is leased, many
     * finished events lie before them and a backlog waits behind them. Nothing can be claimed, and
     * the claim must say so quickly, because it runs while holding the one database lock that every
     * worker, the dispatcher and the dashboard need. Before the fix each waiting event re-scanned
     * the finished rows, so this claim took seconds and the whole service slowed as the table grew.
     */
    @Test
    void bug4_claimWithNothingClaimableIsFastOnALargeTable() {
        String[] repos = {"me/a", "me/b", "me/c"};
        long future = T0.plus(Duration.ofDays(1)).toEpochMilli();
        db.inTransaction(
                c -> {
                    try (java.sql.PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO events(dedup_key,type,repo,payload,status,attempts,"
                                            + "lease_owner,lease_until,next_try_at)"
                                            + " VALUES(?,'PUSH',?,'{}',?,?,?,?,0)")) {
                        int key = 0;
                        for (int i = 0; i < 9000; i++) {
                            row(ps, "k" + key++, repos[i % 3], "done", 1, null, null);
                        }
                        for (String repo : repos) {
                            row(ps, "k" + key++, repo, "leased", 1, "worker-x", future);
                        }
                        for (int i = 0; i < 1800; i++) {
                            row(ps, "k" + key++, repos[i % 3], "queued", 0, null, null);
                        }
                        ps.executeBatch();
                    }
                    return null;
                });

        long start = System.nanoTime();
        Optional<EventQueue.Lease> lease = queue.claim("worker-y");
        long millis = (System.nanoTime() - start) / 1_000_000;

        assertTrue(lease.isEmpty());
        assertEquals(1800, queue.count(EventQueue.Status.QUEUED));
        assertEquals(3, queue.count(EventQueue.Status.LEASED));
        assertTrue(millis < 1000, "claim took " + millis + " ms");
    }

    /**
     * BUG-5 (found by the second soak run, T8.10). The service runs with assertions on, and the
     * queue checks its rep invariant before and after every call, while holding the database lock.
     * One check read every stored event, so each call cost more as the history grew: after two
     * hours the queue fell behind and never caught up. Here a long history lies behind a single
     * waiting event, and fifty ordinary calls must stay quick.
     */
    @Test
    void bug5_queueCallsStayFastWithALongHistory() {
        String payload = "{\"attributes\":{\"note\":\"" + "x".repeat(600) + "\"}}";
        db.inTransaction(
                c -> {
                    try (java.sql.PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO events(dedup_key,type,repo,payload,status,attempts,"
                                            + "next_try_at) VALUES(?,'PUSH','me/a',?,'done',1,0)")) {
                        for (int i = 0; i < 60_000; i++) {
                            ps.setString(1, "old" + i);
                            ps.setString(2, payload);
                            ps.addBatch();
                        }
                        ps.executeBatch();
                    }
                    return null;
                });
        queue.enqueue(push("new", "me/b", "1"));

        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            assertEquals(1, queue.count(EventQueue.Status.QUEUED));
        }
        long millis = (System.nanoTime() - start) / 1_000_000;

        assertEquals("new", queue.claim("worker-y").orElseThrow().record().id());
        assertTrue(millis < 1000, "50 calls took " + millis + " ms");
    }

    private static void row(
            java.sql.PreparedStatement ps,
            String key,
            String repo,
            String status,
            int attempts,
            String owner,
            Long until)
            throws java.sql.SQLException {
        ps.setString(1, key);
        ps.setString(2, repo);
        ps.setString(3, status);
        ps.setInt(4, attempts);
        ps.setString(5, owner);
        if (until == null) {
            ps.setNull(6, java.sql.Types.INTEGER);
        } else {
            ps.setLong(6, until);
        }
        ps.addBatch();
    }

    @Test
    void nfr6_badArgumentsAreRejected() {
        assertThrows(NullPointerException.class, () -> queue.enqueue(null));
        assertThrows(NullPointerException.class, () -> queue.claim(null));
        assertThrows(IllegalArgumentException.class, () -> queue.claim(" "));
    }
}
