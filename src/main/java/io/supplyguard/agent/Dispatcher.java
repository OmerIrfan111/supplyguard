package io.supplyguard.agent;

import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.EventQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Moves records from the in-memory inbox into the durable {@link EventQueue} and wakes the workers
 * (FR-3, FR-4).
 *
 * <p>This is the message-passing half of the engine: producers (the simulator, later the webhook
 * receiver) only put immutable records into a {@link BlockingQueue}; they share nothing else with
 * the workers. The durable queue is the shared-memory half.
 *
 * <p>Thread safety: one thread runs {@link #run}. The counters are atomics; the inbox, the queue
 * and the semaphore are thread-safe. {@code pending} counts records taken from the inbox but not
 * yet stored, so that {@link Engine#awaitIdle} never sees a record in neither place.
 */
public final class Dispatcher implements Runnable {
    private static final long POLL_MILLIS = 20;

    private final BlockingQueue<TelemetryRecord> inbox;
    private final EventQueue queue;
    private final Semaphore wakeUp;
    private final AtomicBoolean stop;
    private final AtomicLong pending;
    private final AtomicLong accepted = new AtomicLong();
    private final AtomicLong duplicates = new AtomicLong();

    /**
     * Creates a dispatcher.
     *
     * @param inbox where producers put records
     * @param queue the durable queue
     * @param wakeUp released once per stored record
     * @param stop set to true to drain the inbox and exit
     * @param pending records submitted but not yet stored; decremented here
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing runs until {@link #run} is called
     */
    public Dispatcher(
            BlockingQueue<TelemetryRecord> inbox,
            EventQueue queue,
            Semaphore wakeUp,
            AtomicBoolean stop,
            AtomicLong pending) {
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.queue = Objects.requireNonNull(queue, "queue");
        this.wakeUp = Objects.requireNonNull(wakeUp, "wakeUp");
        this.stop = Objects.requireNonNull(stop, "stop");
        this.pending = Objects.requireNonNull(pending, "pending");
    }

    /**
     * Stores records until stopped, then stores what is left in the inbox so nothing submitted is
     * lost (NFR-2).
     *
     * @requires called by one thread only
     * @ensures on return, every record put in the inbox before stop was set is stored
     */
    @Override
    public void run() {
        try {
            while (!stop.get()) {
                TelemetryRecord record = inbox.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (record != null) {
                    store(record);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        drain();
    }

    /**
     * Stores every record now in the inbox. The engine calls it once more after this thread ends,
     * for a record submitted while shutdown began.
     *
     * @requires true
     * @ensures the inbox was empty at some moment during the call
     */
    public void drain() {
        List<TelemetryRecord> rest = new ArrayList<>();
        inbox.drainTo(rest);
        rest.forEach(this::store);
    }

    private void store(TelemetryRecord record) {
        try {
            if (queue.enqueue(record)) {
                accepted.incrementAndGet();
                wakeUp.release();
            } else {
                duplicates.incrementAndGet();
            }
        } finally {
            pending.decrementAndGet();
        }
    }

    /**
     * Counts new events stored.
     *
     * @return records that were not repeats
     * @requires true
     * @ensures nothing is mutated
     */
    public long accepted() {
        return accepted.get();
    }

    /**
     * Counts repeated deliveries dropped.
     *
     * @return records whose dedup key was already stored
     * @requires true
     * @ensures nothing is mutated
     */
    public long duplicates() {
        return duplicates.get();
    }
}
