package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T5.2, T5.3, T5.7, FR-3, NFR-2. The handler here is a probe that only counts, so the tests look at
 * the engine's scheduling alone. Partitions: many repositories, one repository; normal run,
 * shutdown while busy, crash with a lease held. Races are rare, so the scheduling tests repeat.
 */
@Tag("blackbox")
class EngineConcurrencyTest {
    @TempDir Path dir;

    private static TelemetryRecord record(int i, String repo) {
        return new TelemetryRecord(
                "r" + i,
                EventType.PUSH,
                repo,
                Map.of("sha", "sha" + i),
                Instant.parse("2026-12-12T09:00:00Z"));
    }

    /** Counts how often each record is handled and how many run at once per repository. */
    private static final class Probe implements EventHandler {
        final Map<String, AtomicInteger> handled = new ConcurrentHashMap<>();
        final Map<String, AtomicInteger> active = new ConcurrentHashMap<>();
        final AtomicInteger maxActivePerRepo = new AtomicInteger();
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final long sleepMillis;

        Probe(long sleepMillis) {
            this.sleepMillis = sleepMillis;
        }

        @Override
        public void handle(TelemetryRecord record) {
            int now =
                    active.computeIfAbsent(record.repo(), k -> new AtomicInteger())
                            .incrementAndGet();
            maxActivePerRepo.accumulateAndGet(now, Math::max);
            order.add(record.id());
            try {
                if (sleepMillis > 0) {
                    Thread.sleep(sleepMillis);
                } else {
                    Thread.yield();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            handled.computeIfAbsent(record.id(), k -> new AtomicInteger()).incrementAndGet();
            active.get(record.repo()).decrementAndGet();
        }

        int total() {
            return handled.values().stream().mapToInt(AtomicInteger::get).sum();
        }
    }

    @Test
    void t52_eightWorkersHandleAThousandEventsExactlyOnce() throws InterruptedException {
        try (Database db = Database.open(dir.resolve("e.db"), Clock.systemUTC())) {
            EventQueue queue = new EventQueue(db);
            Probe probe = new Probe(0);
            Engine engine = new Engine(queue, probe, 8);
            engine.start();
            for (int i = 0; i < 1000; i++) {
                engine.submit(record(i, "org/repo" + (i % 25)));
            }
            assertTrue(engine.awaitIdle(Duration.ofSeconds(120)));
            engine.shutdown(Duration.ofSeconds(10));
            assertEquals(1000, probe.handled.size());
            assertTrue(probe.handled.values().stream().allMatch(n -> n.get() == 1));
            assertEquals(1000, queue.count(EventQueue.Status.DONE));
            assertEquals(1, probe.maxActivePerRepo.get());
        }
    }

    @RepeatedTest(5)
    void t53_oneRepositoryIsNeverProcessedTwiceAtOnceAndKeepsItsOrder()
            throws InterruptedException {
        try (Database db = Database.open(dir.resolve("o.db"), Clock.systemUTC())) {
            Probe probe = new Probe(0);
            Engine engine = new Engine(new EventQueue(db), probe, 8);
            engine.start();
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                engine.submit(record(i, "org/one"));
                expected.add("r" + i);
            }
            assertTrue(engine.awaitIdle(Duration.ofSeconds(120)));
            engine.shutdown(Duration.ofSeconds(10));
            assertEquals(1, probe.maxActivePerRepo.get());
            assertEquals(expected, probe.order);
        }
    }

    @Test
    void t57_shutdownWhileBusyLeavesTheRestForTheNextRun() throws InterruptedException {
        Path file = dir.resolve("s.db");
        Probe first = new Probe(5);
        try (Database db = Database.open(file, Clock.systemUTC())) {
            Engine engine = new Engine(new EventQueue(db), first, 4);
            engine.start();
            for (int i = 0; i < 300; i++) {
                engine.submit(record(i, "org/repo" + (i % 6)));
            }
            while (first.total() < 30) {
                Thread.sleep(5);
            }
            engine.shutdown(Duration.ofSeconds(10));
        }
        assertTrue(first.total() < 300, "shut down too late to test anything");
        Probe second = new Probe(0);
        try (Database db = Database.open(file, Clock.systemUTC())) {
            EventQueue queue = new EventQueue(db);
            Engine engine = new Engine(queue, second, 4);
            engine.start();
            assertTrue(engine.awaitIdle(Duration.ofSeconds(120)));
            engine.shutdown(Duration.ofSeconds(10));
            assertEquals(300, queue.count(EventQueue.Status.DONE));
        }
        assertEquals(300, first.total() + second.total());
        for (String id : second.handled.keySet()) {
            assertTrue(!first.handled.containsKey(id), id + " was handled twice");
        }
    }

    @Test
    void nfr2_aLeaseLeftByACrashedRunIsReleasedAtStart() throws InterruptedException {
        Path file = dir.resolve("c.db");
        try (Database db = Database.open(file, Clock.systemUTC())) {
            EventQueue queue = new EventQueue(db);
            queue.enqueue(record(1, "org/a"));
            queue.claim("worker-of-a-crashed-run").orElseThrow();
        }
        Probe probe = new Probe(0);
        try (Database db = Database.open(file, Clock.systemUTC())) {
            Engine engine = new Engine(new EventQueue(db), probe, 2);
            engine.start();
            assertTrue(engine.awaitIdle(Duration.ofSeconds(30)));
            engine.shutdown(Duration.ofSeconds(10));
        }
        assertEquals(1, probe.total());
    }

    @Test
    void fr4_repeatedDeliveriesAreCountedAndHandledOnce() throws InterruptedException {
        try (Database db = Database.open(dir.resolve("d.db"), Clock.systemUTC())) {
            Probe probe = new Probe(0);
            Engine engine = new Engine(new EventQueue(db), probe, 2);
            engine.start();
            for (int i = 0; i < 10; i++) {
                engine.submit(record(i % 4, "org/a"));
            }
            assertTrue(engine.awaitIdle(Duration.ofSeconds(30)));
            engine.shutdown(Duration.ofSeconds(10));
            assertEquals(4, probe.total());
            assertEquals(4, engine.accepted());
            assertEquals(6, engine.duplicates());
        }
    }

    @Test
    void nfr2_aFailingEventIsRetriedLaterAndOthersGoOn() throws InterruptedException {
        try (Database db = Database.open(dir.resolve("f.db"), Clock.systemUTC())) {
            EventQueue queue = new EventQueue(db);
            AtomicInteger calls = new AtomicInteger();
            EventHandler flaky =
                    r -> {
                        if (r.repo().equals("org/bad")) {
                            calls.incrementAndGet();
                            throw new IllegalStateException("simulated failure");
                        }
                    };
            Engine engine = new Engine(queue, flaky, 2);
            engine.start();
            engine.submit(record(1, "org/bad"));
            engine.submit(record(2, "org/good"));
            while (queue.count(EventQueue.Status.DONE) < 1) {
                Thread.sleep(5);
            }
            engine.shutdown(Duration.ofSeconds(10));
            assertEquals(1, calls.get());
            assertEquals(1, queue.count(EventQueue.Status.QUEUED));
        }
    }
}
