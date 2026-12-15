package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Partitions. lease when the handler ends: still held, lost to another worker (BUG-6); handler
 * time: shorter than a lease, longer than a lease (BUG-6). The clock is moved by hand, so a lease
 * of minutes ends in milliseconds.
 */
@Tag("whitebox")
class RepoAgentWorkerTest {
    private static final Instant T0 = Instant.parse("2026-12-15T10:00:00Z");
    private static final int WAIT_SECONDS = 20;

    @TempDir Path dir;
    private final AtomicReference<Instant> now = new AtomicReference<>(T0);
    private final AtomicBoolean stop = new AtomicBoolean();
    private Database db;
    private EventQueue queue;
    private Thread thread;

    @BeforeEach
    void open() {
        Clock clock =
                new Clock() {
                    @Override
                    public ZoneOffset getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(java.time.ZoneId zone) {
                        return this;
                    }

                    @Override
                    public Instant instant() {
                        return now.get();
                    }
                };
        db = Database.open(dir.resolve("sg.db"), clock);
        queue = new EventQueue(db);
    }

    @AfterEach
    void close() throws InterruptedException {
        stop.set(true);
        if (thread != null) {
            thread.join(Duration.ofSeconds(WAIT_SECONDS));
        }
        db.close();
    }

    private void pass(Duration time) {
        now.updateAndGet(t -> t.plus(time));
    }

    private static TelemetryRecord push(String repo) {
        return new TelemetryRecord("push-" + repo, EventType.PUSH, repo, Map.of("sha", "abc"), T0);
    }

    private void start(RepoAgentWorker worker) {
        thread = Thread.ofPlatform().name("worker-under-test").start(worker);
    }

    @Test
    void bug6_aWorkerThatLostItsLeaseGoesOnWithTheNextEvent() throws InterruptedException {
        queue.enqueue(push("me/slow"));
        CountDownLatch nextDone = new CountDownLatch(1);
        start(
                new RepoAgentWorker(
                        "worker-0",
                        queue,
                        record -> {
                            if (record.repo().equals("me/slow")) {
                                // As after a long pause of the whole process: the lease ran out
                                // and another worker has the event.
                                pass(Duration.ofMinutes(6));
                                assertTrue(queue.claim("other").isPresent());
                                queue.enqueue(push("me/next"));
                            } else {
                                nextDone.countDown();
                            }
                        },
                        stop,
                        new Semaphore(0)));

        assertTrue(
                nextDone.await(WAIT_SECONDS, TimeUnit.SECONDS),
                "the worker stopped after it lost a lease");
        stop.set(true);
        thread.join(Duration.ofSeconds(WAIT_SECONDS));
        assertEquals(1, queue.count(EventQueue.Status.LEASED), "the other worker keeps its event");
        assertEquals(1, queue.count(EventQueue.Status.DONE));
    }

    @Test
    void bug6_anEventThatTakesLongerThanALeaseIsNotGivenToAnotherWorker()
            throws InterruptedException {
        queue.enqueue(push("me/slow"));
        AtomicBoolean takenTwice = new AtomicBoolean();
        CountDownLatch handled = new CountDownLatch(1);
        start(
                new RepoAgentWorker(
                        "worker-0",
                        queue,
                        record -> {
                            // Ten minutes of work, twice the length of a lease.
                            for (int minute = 0; minute < 10; minute++) {
                                pass(Duration.ofMinutes(1));
                                pause(100);
                                if (queue.claim("other").isPresent()) {
                                    takenTwice.set(true);
                                }
                            }
                            handled.countDown();
                        },
                        stop,
                        new Semaphore(0),
                        Duration.ofMillis(5)));

        assertTrue(handled.await(WAIT_SECONDS, TimeUnit.SECONDS));
        stop.set(true);
        thread.join(Duration.ofSeconds(WAIT_SECONDS));
        assertFalse(takenTwice.get(), "a second worker was given the same event");
        assertEquals(1, queue.count(EventQueue.Status.DONE));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
