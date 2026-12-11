package io.supplyguard.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.agent.ConsoleAdapter;
import io.supplyguard.agent.RecordingAdapter;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Command;
import io.supplyguard.core.Outcome;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.PolicyVersions;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T5.1, T5.4, T5.6, T5.8: the whole offline pipeline (FR-21, FR-22, NFR-7). Partitions: default
 * policy, policy changed under load; one run, two runs with one seed; repeated deliveries.
 */
@Tag("blackbox")
class SimulationTest {
    private static final Instant START = Instant.parse("2026-12-12T09:00:00Z");
    @TempDir Path dir;

    private static String defaultPolicy() throws IOException {
        return Files.readString(Path.of("policies/default.policy"));
    }

    private static PolicyHolder holder(Database db, String text) {
        PolicyHolder holder = new PolicyHolder(new PolicyVersions(db));
        assertTrue(holder.reload(text).activated());
        return holder;
    }

    private static Simulation feed(Simulation sim, long seed, int events)
            throws InterruptedException {
        sim.start();
        for (var r : new TelemetrySimulator(seed, SimulatedWorld.demo(), START).take(events)) {
            sim.submit(r);
        }
        assertTrue(sim.awaitIdle(Duration.ofSeconds(120)));
        sim.shutdown(Duration.ofSeconds(10));
        return sim;
    }

    private static List<AuditRecord> oldestFirst(Database db) {
        List<AuditRecord> rows =
                new java.util.ArrayList<>(new AuditStore(db).list(Integer.MAX_VALUE));
        java.util.Collections.reverse(rows);
        return rows;
    }

    @Test
    void t51_recordsBecomeFindingsDecisionsCommandsAndAuditRows() throws Exception {
        StringWriter console = new StringWriter();
        try (Database db = Database.open(dir.resolve("t51.db"), Clock.systemUTC())) {
            Simulation sim =
                    new Simulation(
                            db,
                            SimulatedWorld.demo(),
                            holder(db, defaultPolicy()),
                            new ConsoleAdapter(new PrintWriter(console, true)),
                            4);
            feed(sim, 42, 200);
            List<AuditRecord> rows = oldestFirst(db);
            assertEquals(
                    Set.of(ActionType.values()),
                    rows.stream().map(AuditRecord::action).collect(Collectors.toSet()));
            assertTrue(rows.stream().anyMatch(r -> r.outcome() == Outcome.SUCCEEDED));
            assertTrue(rows.stream().anyMatch(r -> r.outcome() == Outcome.DUPLICATE));
            assertFalse(sim.snapshot("sim/shop-web").openFindings().isEmpty());
            assertTrue(console.toString().contains("OPEN_FIX_PR"), console.toString());
            assertEquals(0, new EventQueue(db).count(EventQueue.Status.DEAD));
        }
    }

    @RepeatedTest(20)
    void t54_noActionIsLostOrRepeated(RepetitionInfo info) throws Exception {
        try (Database db = Database.open(dir.resolve("t54.db"), Clock.systemUTC())) {
            RecordingAdapter adapter = new RecordingAdapter();
            Simulation sim =
                    new Simulation(
                            db, SimulatedWorld.demo(), holder(db, defaultPolicy()), adapter, 4);
            feed(sim, info.getCurrentRepetition(), 100);
            List<String> performed = adapter.performed().stream().map(Command::actionKey).toList();
            assertEquals(performed.size(), new HashSet<>(performed).size(), "an action ran twice");
            Set<String> succeeded =
                    oldestFirst(db).stream()
                            .filter(r -> r.outcome() == Outcome.SUCCEEDED)
                            .map(r -> r.action() + ":" + r.findingId())
                            .collect(Collectors.toSet());
            Set<String> performedTypes =
                    adapter.performed().stream()
                            .map(c -> c.type() + ":" + c.findingId())
                            .collect(Collectors.toSet());
            assertEquals(performedTypes, succeeded);
            EventQueue queue = new EventQueue(db);
            assertEquals(sim.accepted(), queue.count(EventQueue.Status.DONE));
            assertEquals(100, sim.accepted() + sim.duplicates());
        }
    }

    @Test
    void t56_eachDecisionUsesOneCompletePolicyWhileItChanges() throws Exception {
        String ticketAll = "IF severity >= LOW THEN ticket\n";
        String logAll = "IF severity >= LOW THEN log\n";
        try (Database db = Database.open(dir.resolve("t56.db"), Clock.systemUTC())) {
            PolicyHolder holder = holder(db, ticketAll);
            String ticketHash = holder.current().orElseThrow().hash();
            Simulation sim =
                    new Simulation(db, SimulatedWorld.demo(), holder, new RecordingAdapter(), 4);
            AtomicBoolean stop = new AtomicBoolean();
            Thread changer =
                    new Thread(
                            () -> {
                                boolean flip = false;
                                while (!stop.get()) {
                                    holder.reload(flip ? ticketAll : logAll);
                                    flip = !flip;
                                    Thread.onSpinWait();
                                }
                            });
            changer.start();
            try {
                feed(sim, 9, 300);
            } finally {
                stop.set(true);
                changer.join();
            }
            List<AuditRecord> rows = oldestFirst(db);
            Set<String> hashes =
                    rows.stream().map(AuditRecord::policyHash).collect(Collectors.toSet());
            assertTrue(hashes.size() == 2, "the policy never changed during the run: " + hashes);
            for (AuditRecord r : rows) {
                ActionType expected =
                        r.policyHash().equals(ticketHash)
                                ? ActionType.OPEN_TICKET
                                : ActionType.WRITE_LOG;
                assertEquals(expected, r.action(), r.toString());
            }
            Map<String, Set<String>> hashesPerDecision =
                    rows.stream()
                            .collect(
                                    Collectors.groupingBy(
                                            r -> r.eventId() + "/" + r.findingId(),
                                            Collectors.mapping(
                                                    AuditRecord::policyHash, Collectors.toSet())));
            assertTrue(hashesPerDecision.values().stream().allMatch(s -> s.size() == 1));
        }
    }

    @Test
    void t58_theSameSeedGivesTheSameDecisionsPerRepository() throws Exception {
        Map<String, List<String>> first = perRepo("a.db");
        Map<String, List<String>> second = perRepo("b.db");
        assertFalse(first.isEmpty());
        assertEquals(first, second);
    }

    private Map<String, List<String>> perRepo(String file) throws Exception {
        try (Database db = Database.open(dir.resolve(file), Clock.systemUTC())) {
            Simulation sim =
                    new Simulation(
                            db,
                            SimulatedWorld.demo(),
                            holder(db, defaultPolicy()),
                            new RecordingAdapter(),
                            4);
            feed(sim, 42, 150);
            return oldestFirst(db).stream()
                    .collect(
                            Collectors.groupingBy(
                                    AuditRecord::repo,
                                    Collectors.mapping(
                                            r ->
                                                    r.eventId()
                                                            + " "
                                                            + r.findingId()
                                                            + " "
                                                            + r.action()
                                                            + " "
                                                            + r.outcome(),
                                            Collectors.toList())));
        }
    }
}
