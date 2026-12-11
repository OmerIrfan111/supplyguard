package io.supplyguard.agent;

import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.store.EventQueue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The concurrent execution engine: one dispatcher thread and a pool of {@link RepoAgentWorker}
 * threads around the durable {@link EventQueue} (FR-3, NFR-2, NFR-7).
 *
 * <pre>
 * producers --submit--> inbox (BlockingQueue) --Dispatcher--> EventQueue (SQLite)
 *                                                                |  claim, one lease per repo
 *                                                    RepoAgentWorker x N --> EventHandler
 * </pre>
 *
 * <p>Life cycle: created, then {@link #start} once, then {@link #shutdown} once.
 *
 * <p>Thread safety: {@link #submit}, {@link #awaitIdle}, the counters and {@link #shutdown} may be
 * called from any thread. Shared state is either confined to its thread (each worker's loop),
 * immutable (records), or thread-safe (the inbox, atomics, the semaphore, and the queue, which
 * serializes every operation on the database lock). Lock order: the engine itself takes no lock; a
 * handler may take the RepoGrid lock and then the database lock, never the reverse.
 */
public final class Engine {
    private static final int INBOX_CAPACITY = 10_000;
    private static final long IDLE_POLL_MILLIS = 10;

    private final EventQueue queue;
    private final EventHandler handler;
    private final int workers;
    private final BlockingQueue<TelemetryRecord> inbox = new LinkedBlockingQueue<>(INBOX_CAPACITY);
    private final Semaphore wakeUp = new Semaphore(0);
    private final AtomicBoolean stopDispatcher = new AtomicBoolean();
    private final AtomicBoolean stopWorkers = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicLong pending = new AtomicLong();
    private final Dispatcher dispatcher;
    private final List<Thread> threads = new ArrayList<>();

    /**
     * Creates an engine that is not yet running.
     *
     * @param queue the durable queue
     * @param handler processes each event
     * @param workers how many worker threads to run
     * @throws NullPointerException if an object argument is null
     * @throws IllegalArgumentException if workers is not from 1 to 64
     * @requires true
     * @ensures no thread is started
     */
    public Engine(EventQueue queue, EventHandler handler, int workers) {
        this.queue = Objects.requireNonNull(queue, "queue");
        this.handler = Objects.requireNonNull(handler, "handler");
        if (workers < 1 || workers > 64) {
            throw new IllegalArgumentException("workers must be from 1 to 64");
        }
        this.workers = workers;
        this.dispatcher = new Dispatcher(inbox, queue, wakeUp, stopDispatcher, pending);
    }

    /**
     * Releases leases left by an earlier run and starts the threads.
     *
     * @throws IllegalStateException if already started
     * @requires no other process uses the same database
     * @ensures the dispatcher and the workers are running
     */
    public synchronized void start() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("The engine was already started");
        }
        queue.recover();
        threads.add(Thread.ofPlatform().name("supplyguard-dispatcher").start(dispatcher));
        for (int i = 0; i < workers; i++) {
            RepoAgentWorker worker =
                    new RepoAgentWorker("worker-" + i, queue, handler, stopWorkers, wakeUp);
            threads.add(Thread.ofPlatform().name("supplyguard-worker-" + i).start(worker));
        }
    }

    /**
     * Hands a record to the engine, waiting if the inbox is full.
     *
     * @param record the event
     * @throws NullPointerException if record is null
     * @throws IllegalStateException if the engine is shutting down
     * @throws InterruptedException if interrupted while waiting for space
     * @requires true
     * @ensures the record will be stored, even if shutdown begins right after
     */
    public void submit(TelemetryRecord record) throws InterruptedException {
        Objects.requireNonNull(record, "record");
        if (stopDispatcher.get()) {
            throw new IllegalStateException("The engine is shutting down");
        }
        pending.incrementAndGet();
        try {
            inbox.put(record);
        } catch (InterruptedException e) {
            pending.decrementAndGet();
            throw e;
        }
    }

    /**
     * Waits until every submitted record is stored and no event is queued or being handled.
     *
     * @param timeout the longest time to wait
     * @return true if the engine became idle in time
     * @throws InterruptedException if interrupted while waiting
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (pending.get() == 0
                    && queue.count(EventQueue.Status.QUEUED) == 0
                    && queue.count(EventQueue.Status.LEASED) == 0) {
                return true;
            }
            Thread.sleep(IDLE_POLL_MILLIS);
        }
        return false;
    }

    /**
     * Stops gracefully: stores every submitted record, lets each worker finish its current event,
     * then waits for the threads. Events not yet handled stay queued for the next run.
     *
     * @param timeout the longest time to wait for the threads
     * @return true if every thread ended in time
     * @throws InterruptedException if interrupted while waiting
     * @requires {@link #start} was called
     * @ensures no event is left leased by this engine if the result is true
     */
    public synchronized boolean shutdown(Duration timeout) throws InterruptedException {
        stopDispatcher.set(true);
        threads.get(0).join(timeout.toMillis());
        dispatcher.drain();
        stopWorkers.set(true);
        wakeUp.release(workers);
        long deadline = System.nanoTime() + timeout.toNanos();
        boolean all = !threads.get(0).isAlive();
        for (Thread t : threads.subList(1, threads.size())) {
            long left = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
            t.join(left);
            all &= !t.isAlive();
        }
        return all;
    }

    /**
     * Counts new events stored.
     *
     * @return records that were not repeats
     * @requires true
     * @ensures nothing is mutated
     */
    public long accepted() {
        return dispatcher.accepted();
    }

    /**
     * Counts repeated deliveries dropped.
     *
     * @return records whose dedup key was already stored
     * @requires true
     * @ensures nothing is mutated
     */
    public long duplicates() {
        return dispatcher.duplicates();
    }
}
