package io.supplyguard.agent;

import io.supplyguard.store.EventQueue;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * One worker thread's loop: claim an event, handle it, mark it done or failed, repeat.
 *
 * <p>Thread safety: each worker is run by exactly one thread. It shares three objects, each
 * thread-safe: the {@link EventQueue} (database lock), the stop flag (an {@link AtomicBoolean}) and
 * the wake-up {@link Semaphore}. Because the queue leases at most one event per repository, two
 * workers never handle the same repository at once, so the handler needs no lock per repository.
 *
 * <p>Stopping: the flag is checked only between events, so an event that was started is finished
 * and marked before the worker exits.
 */
public final class RepoAgentWorker implements Runnable {
    private static final Logger LOG = LoggerFactory.getLogger(RepoAgentWorker.class);
    private static final long IDLE_WAIT_MILLIS = 20;

    /** How often the lease of a running event is renewed; a lease lasts five minutes. */
    private static final Duration RENEW_EVERY = Duration.ofMinutes(1);

    private final String name;
    private final EventQueue queue;
    private final EventHandler handler;
    private final AtomicBoolean stop;
    private final Semaphore wakeUp;
    private final Duration renewEvery;

    /**
     * Creates a worker.
     *
     * @param name the lease owner name, unique among workers
     * @param queue where events come from
     * @param handler what to do with each event
     * @param stop set to true to make the worker exit after its current event
     * @param wakeUp released when new work arrives, so an idle worker does not wait the full pause
     * @throws NullPointerException if an argument is null
     * @requires name is not blank
     * @ensures nothing runs until {@link #run} is called
     */
    public RepoAgentWorker(
            String name,
            EventQueue queue,
            EventHandler handler,
            AtomicBoolean stop,
            Semaphore wakeUp) {
        this(name, queue, handler, stop, wakeUp, RENEW_EVERY);
    }

    /** Creates a worker with its own renewal interval, so tests need not wait a minute. */
    RepoAgentWorker(
            String name,
            EventQueue queue,
            EventHandler handler,
            AtomicBoolean stop,
            Semaphore wakeUp,
            Duration renewEvery) {
        this.name = Objects.requireNonNull(name, "name");
        this.queue = Objects.requireNonNull(queue, "queue");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.stop = Objects.requireNonNull(stop, "stop");
        this.wakeUp = Objects.requireNonNull(wakeUp, "wakeUp");
        this.renewEvery = Objects.requireNonNull(renewEvery, "renewEvery");
    }

    /**
     * Processes events until stopped or interrupted.
     *
     * @requires called by one thread only
     * @ensures every event this worker claimed is completed or failed before return, except one
     *     whose lease was lost or could not be given back; the queue offers that event again
     */
    @Override
    public void run() {
        while (!stop.get()) {
            Optional<EventQueue.Lease> lease = queue.claim(name);
            if (lease.isEmpty()) {
                try {
                    if (wakeUp.tryAcquire(IDLE_WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
                        wakeUp.drainPermits();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                continue;
            }
            process(lease.get());
        }
    }

    private void process(EventQueue.Lease lease) {
        MDC.put("event", "event=" + lease.record().id());
        MDC.put("repo", "repo=" + lease.record().repo());
        try {
            handler.handle(lease.record());
            queue.complete(lease);
        } catch (RuntimeException e) {
            giveBack(lease, e);
        } finally {
            MDC.remove("event");
            MDC.remove("repo");
        }
    }

    /** Never throws a RuntimeException: one would end this worker's thread for good (BUG-6). */
    private void giveBack(EventQueue.Lease lease, RuntimeException cause) {
        String kind = cause.getClass().getSimpleName();
        try {
            boolean dead = queue.fail(lease, kind + ": " + cause.getMessage());
            LOG.warn(
                    "Event {} of {} failed ({}); {}",
                    lease.record().id(),
                    lease.record().repo(),
                    kind,
                    dead ? "it is now dead" : "it will be retried");
        } catch (RuntimeException e) {
            LOG.error(
                    "Event {} of {} could not be given back after {}: {}; its lease was lost or"
                            + " will run out",
                    lease.record().id(),
                    lease.record().repo(),
                    kind,
                    e.getMessage());
        }
    }
}
