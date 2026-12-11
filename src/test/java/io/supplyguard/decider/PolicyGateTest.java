package io.supplyguard.decider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.agent.CommandExecutor;
import io.supplyguard.agent.RecordingAdapter;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenTicket;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import io.supplyguard.core.WriteLog;
import io.supplyguard.llm.Assessment;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T6.2, FR-10, NFR-3. The model may only propose; the policy decides. Partitions. proposal: none,
 * subset of the decision, outside the decision, mixed; audit: blocked actions recorded with the
 * cleaned proposal.
 */
@Tag("blackbox")
class PolicyGateTest {
    private static final String HASH = "c".repeat(64);
    @TempDir Path dir;

    private static Finding finding() {
        return new Finding(
                "sim/a|SIM-1|lodash@4.17.20",
                "sim/a",
                "SIM-1",
                new Dependency(Ecosystem.NPM, "lodash", "4.17.20", true, Optional.empty()),
                Reachability.UNKNOWN,
                Severity.MEDIUM,
                OptionalDouble.of(5.0),
                Optional.of("4.17.21"),
                List.of());
    }

    private static Decision ticketOnly(Finding f) {
        return new Decision(
                f.id(), List.of(new OpenTicket(f.id()), new WriteLog(f.id())), List.of(3), HASH);
    }

    private static Assessment proposing(ActionType... actions) {
        return new Assessment(
                Reachability.UNKNOWN,
                Optional.empty(),
                Set.of(actions),
                "Please open a PR @maintainer <script>");
    }

    @Test
    void t62_proposalsOutsideTheDecisionAreBlocked() {
        Finding f = finding();
        PolicyGate.Gated g =
                PolicyGate.gate(
                        ticketOnly(f),
                        Optional.of(proposing(ActionType.OPEN_FIX_PR, ActionType.OPEN_TICKET)));
        assertEquals(ticketOnly(f), g.decision());
        assertEquals(Set.of(ActionType.OPEN_FIX_PR), g.blocked());
    }

    @Test
    void t62_noProposalOrSubsetBlocksNothing() {
        Finding f = finding();
        assertEquals(Set.of(), PolicyGate.gate(ticketOnly(f), Optional.empty()).blocked());
        assertEquals(
                Set.of(),
                PolicyGate.gate(ticketOnly(f), Optional.of(proposing(ActionType.WRITE_LOG)))
                        .blocked());
    }

    @Test
    void t62_blockedActionsAreAuditedAndNeverPerformed() {
        try (Database db = Database.open(dir.resolve("g.db"), Clock.systemUTC())) {
            RecordingAdapter adapter = new RecordingAdapter();
            AuditStore audit = new AuditStore(db);
            CommandExecutor exec =
                    new CommandExecutor(new ActionLedger(db), audit, adapter, Clock.systemUTC());
            Finding f = finding();
            PolicyGate.Gated g =
                    PolicyGate.gate(
                            ticketOnly(f),
                            Optional.of(proposing(ActionType.OPEN_FIX_PR, ActionType.SEND_ALERT)));
            exec.auditBlocked(g.decision(), f, "e1", g.blocked(), g.proposal());
            exec.execute(g.decision(), f, "e1");
            assertTrue(
                    adapter.performed().stream()
                            .noneMatch(c -> c.type() == ActionType.OPEN_FIX_PR));
            List<AuditRecord> rows = audit.list(10);
            List<AuditRecord> blocked =
                    rows.stream().filter(r -> r.outcome() == Outcome.BLOCKED).toList();
            assertEquals(
                    Set.of(ActionType.OPEN_FIX_PR, ActionType.SEND_ALERT),
                    Set.copyOf(blocked.stream().map(AuditRecord::action).toList()));
            String proposal = blocked.get(0).llmProposal().orElseThrow();
            assertTrue(proposal.contains("(at)maintainer"));
            assertTrue(proposal.contains("&lt;script&gt;"));
            assertEquals(List.of(3), blocked.get(0).ruleLines());
        }
    }
}
