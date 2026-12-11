package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T5.5: a race in a naive claim, and its fix. The naive claim checks whether an event is free and
 * then marks it taken in two steps. Each step is atomic (the map is a ConcurrentHashMap), but the
 * pair is not, so two workers can both see the event as free and both take it. The fix makes the
 * check and the mark one atomic action under a lock, which is what {@link EventQueue#claim} does
 * with the database lock and one transaction.
 *
 * <p>Races depend on timing, so a plain test might pass by luck. A one millisecond pause between
 * the check and the mark widens the window so the naive version fails in practically every round,
 * and the test repeats 100 rounds.
 *
 * <p>Partitions. claim implementation: naive check-then-act, locked, real queue; contention: two
 * threads per event (naive, locked), eight threads per event (real queue).
 */
@Tag("whitebox")
class ClaimRaceTest {
    private static final int ROUNDS = 100;
    @TempDir Path dir;

    /** Check-then-act without a lock. */
    static class NaiveClaim {
        final Map<String, String> owner = new ConcurrentHashMap<>();

        Optional<String> claim(String event, String worker) throws InterruptedException {
            if (owner.containsKey(event)) { // check
                return Optional.empty();
            }
            Thread.sleep(1); // the window: another worker can check now
            owner.put(event, worker); // act
            return Optional.of(event);
        }
    }

    /** The same steps, made atomic by one lock. */
    static final class LockedClaim extends NaiveClaim {
        @Override
        synchronized Optional<String> claim(String event, String worker)
                throws InterruptedException {
            return super.claim(event, worker);
        }
    }

    /** Counts the rounds in which both workers got the event. */
    private static int doubleClaims(java.util.function.Supplier<NaiveClaim> make) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int doubles = 0;
        try {
            for (int round = 0; round < ROUNDS; round++) {
                NaiveClaim claim = make.get();
                CountDownLatch go = new CountDownLatch(1);
                Future<Optional<String>> a =
                        pool.submit(
                                () -> {
                                    go.await();
                                    return claim.claim("e", "A");
                                });
                Future<Optional<String>> b =
                        pool.submit(
                                () -> {
                                    go.await();
                                    return claim.claim("e", "B");
                                });
                go.countDown();
                if (a.get().isPresent() && b.get().isPresent()) {
                    doubles++;
                }
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
        return doubles;
    }

    @Test
    void t55_naiveClaimLetsTwoWorkersTakeTheSameEvent() throws Exception {
        assertTrue(
                doubleClaims(NaiveClaim::new) > 0,
                "the race did not show in " + ROUNDS + " rounds");
    }

    @Test
    void t55_lockedClaimNeverDoes() throws Exception {
        assertEquals(0, doubleClaims(LockedClaim::new));
    }

    @Test
    void t55_theRealQueueGivesEachEventToOneWorker() throws Exception {
        try (Database db = Database.open(dir.resolve("r.db"), Clock.systemUTC())) {
            EventQueue queue = new EventQueue(db);
            ExecutorService pool = Executors.newFixedThreadPool(8);
            try {
                for (int round = 0; round < ROUNDS; round++) {
                    queue.enqueue(
                            new TelemetryRecord(
                                    "x" + round,
                                    EventType.PUSH,
                                    "org/r" + round,
                                    Map.of("sha", "s" + round),
                                    Instant.EPOCH));
                    CountDownLatch go = new CountDownLatch(1);
                    var futures = new java.util.ArrayList<Future<Optional<EventQueue.Lease>>>();
                    for (int w = 0; w < 8; w++) {
                        String name = "w" + w;
                        futures.add(
                                pool.submit(
                                        () -> {
                                            go.await();
                                            return queue.claim(name);
                                        }));
                    }
                    go.countDown();
                    int winners = 0;
                    for (var f : futures) {
                        Optional<EventQueue.Lease> lease = f.get();
                        if (lease.isPresent()) {
                            winners++;
                            queue.complete(lease.get());
                        }
                    }
                    assertEquals(1, winners, "round " + round);
                }
            } finally {
                pool.shutdownNow();
                pool.awaitTermination(5, TimeUnit.SECONDS);
            }
        }
    }
}
