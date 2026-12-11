package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.adt.RepoGrid;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.llm.Assessment;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import io.supplyguard.store.PolicyVersions;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T6.2 end to end, FR-12. A model proposal reaches the processor; the policy allows only a ticket,
 * so the proposed pull request is audited as BLOCKED and never performed.
 *
 * <p>Partitions. model proposal: an action outside the policy's decision (blocked); policy
 * decision: ticket only (performed).
 */
@Tag("blackbox")
class EventProcessorGateTest {
    @TempDir Path dir;

    @Test
    void t62_processorAuditsBlockedProposals() {
        Finding f =
                new Finding(
                        "me/demo|GHSA-x|lodash@1.0.0",
                        "me/demo",
                        "GHSA-x",
                        new Dependency(Ecosystem.NPM, "lodash", "1.0.0", true, Optional.empty()),
                        Reachability.UNKNOWN,
                        Severity.MEDIUM,
                        OptionalDouble.of(5.0),
                        Optional.of("1.0.1"),
                        List.of());
        Assessment proposal =
                new Assessment(
                        Reachability.UNKNOWN,
                        Optional.empty(),
                        Set.of(ActionType.OPEN_FIX_PR),
                        "open a PR");
        Analyzer analyzer =
                r ->
                        new Analyzer.Analysis(
                                List.of(f.dependency()), List.of(f), Map.of(f.id(), proposal));
        try (Database db = Database.open(dir.resolve("p.db"), Clock.systemUTC())) {
            PolicyHolder holder = new PolicyHolder(new PolicyVersions(db));
            assertTrue(holder.reload("IF severity >= LOW THEN ticket\n").activated());
            RecordingAdapter adapter = new RecordingAdapter();
            AuditStore audit = new AuditStore(db);
            EventProcessor p =
                    new EventProcessor(
                            analyzer,
                            new RepoGrid(),
                            holder,
                            new CommandExecutor(
                                    new ActionLedger(db), audit, adapter, Clock.systemUTC()));
            p.handle(
                    new TelemetryRecord(
                            "e1", EventType.PUSH, "me/demo", Map.of("sha", "abc"), Instant.now()));
            assertEquals(
                    List.of(ActionType.OPEN_TICKET),
                    adapter.performed().stream().map(c -> c.type()).toList());
            List<AuditRecord> rows = audit.list(10);
            AuditRecord blocked =
                    rows.stream()
                            .filter(r -> r.outcome() == Outcome.BLOCKED)
                            .findFirst()
                            .orElseThrow();
            assertEquals(ActionType.OPEN_FIX_PR, blocked.action());
            assertTrue(blocked.llmProposal().orElseThrow().contains("open a PR"));
        }
    }
}
