package io.supplyguard.sim;

import io.supplyguard.adt.RepoGrid;
import io.supplyguard.adt.RepoSnapshot;
import io.supplyguard.agent.ActionAdapter;
import io.supplyguard.agent.CommandExecutor;
import io.supplyguard.agent.Engine;
import io.supplyguard.agent.EventProcessor;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

/**
 * The whole pipeline wired for offline runs: simulated analysis, the real policy, the real engine,
 * queue, ledger and audit store, and an action adapter of the caller's choice (T5.1).
 *
 * <p>Thread safety: as {@link Engine}; the grid is thread-safe.
 */
public final class Simulation {
    private final RepoGrid grid = new RepoGrid();
    private final Engine engine;

    /**
     * Wires the pipeline over an open database.
     *
     * @param db the database for the queue, ledger and audit
     * @param world the simulated repositories and advisories
     * @param policies holds the active policy
     * @param adapter performs commands
     * @param workers how many worker threads
     * @throws NullPointerException if an object argument is null
     * @throws IllegalArgumentException if workers is not from 1 to 64
     * @requires a policy is active in policies before events arrive
     * @ensures every simulated repository is registered in the grid; no thread runs yet
     */
    public Simulation(
            Database db,
            SimulatedWorld world,
            PolicyHolder policies,
            ActionAdapter adapter,
            int workers) {
        Objects.requireNonNull(db, "db");
        world.repos().forEach(grid::register);
        CommandExecutor executor =
                new CommandExecutor(
                        new ActionLedger(db), new AuditStore(db), adapter, Clock.systemUTC());
        EventProcessor processor =
                new EventProcessor(new SimulatedAnalyzer(world), grid, policies, executor);
        this.engine = new Engine(new EventQueue(db), processor, workers);
    }

    /**
     * Starts the threads.
     *
     * @requires not started before
     * @ensures the engine is running
     */
    public void start() {
        engine.start();
    }

    /**
     * Hands a record to the engine.
     *
     * @param record the event
     * @throws InterruptedException if interrupted while the inbox is full
     * @requires started
     * @ensures the record will be stored
     */
    public void submit(TelemetryRecord record) throws InterruptedException {
        engine.submit(record);
    }

    /**
     * Waits until all work is done.
     *
     * @param timeout the longest wait
     * @return true if idle in time
     * @throws InterruptedException if interrupted
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        return engine.awaitIdle(timeout);
    }

    /**
     * Stops gracefully.
     *
     * @param timeout the longest wait for the threads
     * @return true if every thread ended in time
     * @throws InterruptedException if interrupted
     * @requires started
     * @ensures unfinished events stay queued for the next run
     */
    public boolean shutdown(Duration timeout) throws InterruptedException {
        return engine.shutdown(timeout);
    }

    /**
     * Copies one repository's current state.
     *
     * @param repo a simulated repository
     * @return an immutable snapshot
     * @throws IllegalArgumentException if repo is not simulated
     * @requires true
     * @ensures nothing is mutated
     */
    public RepoSnapshot snapshot(String repo) {
        return grid.snapshot(repo);
    }

    /**
     * Counts new events.
     *
     * @return events stored
     * @requires true
     * @ensures nothing is mutated
     */
    public long accepted() {
        return engine.accepted();
    }

    /**
     * Counts repeated deliveries.
     *
     * @return records dropped as repeats
     * @requires true
     * @ensures nothing is mutated
     */
    public long duplicates() {
        return engine.duplicates();
    }
}
