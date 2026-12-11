package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.ActionResult;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.SendAlert;
import io.supplyguard.core.Severity;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-19, FR-20, NFR-2. Partitions: first execution, repeated execution, adapter failure then retry.
 * Every execution leaves one audit row per command.
 */
@Tag("blackbox")
class CommandExecutorTest {
    private static final String HASH = "b".repeat(64);
    @TempDir Path dir;

    private static Finding finding() {
        return new Finding(
                "sim/a|SIM-1|lodash@4.17.20",
                "sim/a",
                "SIM-1",
                new Dependency(Ecosystem.NPM, "lodash", "4.17.20", true, Optional.empty()),
                Reachability.UNKNOWN,
                Severity.HIGH,
                OptionalDouble.of(7.2),
                Optional.of("4.17.21"),
                List.of());
    }

    private static Decision decision(Finding f) {
        return new Decision(
                f.id(),
                List.of(new OpenFixPr(f.id()), new SendAlert(f.id(), Channel.SLACK)),
                List.of(1),
                HASH);
    }

    @Test
    void fr19_eachActionRunsOnceAndRepeatsAreRecordedAsDuplicates() {
        try (Database db = Database.open(dir.resolve("x.db"), Clock.systemUTC())) {
            RecordingAdapter adapter = new RecordingAdapter();
            AuditStore audit = new AuditStore(db);
            CommandExecutor exec =
                    new CommandExecutor(new ActionLedger(db), audit, adapter, Clock.systemUTC());
            Finding f = finding();
            List<ActionResult> first = exec.execute(decision(f), f, "e1");
            List<ActionResult> again = exec.execute(decision(f), f, "e2");
            assertEquals(
                    List.of(Outcome.SUCCEEDED, Outcome.SUCCEEDED),
                    first.stream().map(ActionResult::outcome).toList());
            assertEquals(
                    List.of(Outcome.DUPLICATE, Outcome.DUPLICATE),
                    again.stream().map(ActionResult::outcome).toList());
            assertEquals(2, adapter.performed().size());
            assertTrue(first.get(0).url().orElseThrow().startsWith("https://"));
            assertEquals(4, audit.list(10).size());
            assertEquals(HASH, audit.list(1).get(0).policyHash());
        }
    }

    @Test
    void nfr2_aFailedActionIsAuditedAndRunsAgainOnRetry() {
        try (Database db = Database.open(dir.resolve("y.db"), Clock.systemUTC())) {
            RecordingAdapter adapter = new RecordingAdapter();
            adapter.failNext(1);
            ActionLedger ledger = new ActionLedger(db);
            AuditStore audit = new AuditStore(db);
            CommandExecutor exec = new CommandExecutor(ledger, audit, adapter, Clock.systemUTC());
            Finding f = finding();
            Decision d = decision(f);
            try {
                exec.execute(d, f, "e1");
            } catch (RuntimeException expected) {
                // the event will be retried by the queue
            }
            assertEquals(Outcome.FAILED, audit.list(1).get(0).outcome());
            assertEquals(
                    Optional.of(ActionLedger.State.STARTED),
                    ledger.state(d.commands().get(0).actionKey()));
            List<ActionResult> retry = exec.execute(d, f, "e1");
            assertEquals(Outcome.SUCCEEDED, retry.get(0).outcome());
            assertEquals(2, adapter.performed().size());
        }
    }
}
