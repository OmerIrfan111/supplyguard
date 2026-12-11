package io.supplyguard.agent;

import io.supplyguard.adt.RepoGrid;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Finding;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.decider.PolicyGate;
import io.supplyguard.policy.Policy;
import io.supplyguard.policy.PolicyEvaluator;
import io.supplyguard.policy.PolicyHolder;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The work done for each event: analyse, update the repository grid, decide with the active policy,
 * execute the commands (FR-13, FR-19, FR-22).
 *
 * <p>Code as data: the policy is a syntax tree loaded at run time; this class executes whatever
 * actions that tree produces for each finding in the live stream.
 *
 * <p>Thread safety: no mutable state of its own. The policy is read once per event from the
 * holder's atomic reference, so every decision of an event uses one complete policy even while
 * another thread reloads it (T5.6). The grid has its own lock; the executor is thread-safe. No lock
 * is held while another is taken: grid calls return before the executor touches the database.
 */
public final class EventProcessor implements EventHandler {
    private static final Logger LOG = LoggerFactory.getLogger(EventProcessor.class);

    private final Analyzer analyzer;
    private final RepoGrid grid;
    private final PolicyHolder policies;
    private final CommandExecutor executor;

    /**
     * Creates a processor.
     *
     * @param analyzer works out findings
     * @param grid the shared repository state
     * @param policies holds the active policy
     * @param executor runs commands
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is processed yet
     */
    public EventProcessor(
            Analyzer analyzer, RepoGrid grid, PolicyHolder policies, CommandExecutor executor) {
        this.analyzer = Objects.requireNonNull(analyzer, "analyzer");
        this.grid = Objects.requireNonNull(grid, "grid");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /**
     * Processes one event.
     *
     * @param record the event
     * @throws IllegalStateException if no policy is active
     * @throws RuntimeException if analysis or an action failed
     * @requires no other thread is handling an event of record.repo()
     * @ensures the grid holds the repository's inventory and findings; every finding's commands
     *     were executed or audited as duplicates
     */
    @Override
    public void handle(TelemetryRecord record) {
        Policy policy =
                policies.current().orElseThrow(() -> new IllegalStateException("No active policy"));
        Analyzer.Analysis analysis = analyzer.analyse(record);
        String repo = record.repo();
        grid.register(repo);
        grid.setInventory(repo, analysis.inventory());
        String sha = record.attributes().get("sha");
        if (sha != null) {
            grid.recordAnalysed(repo, sha);
        }
        for (Finding finding : analysis.findings()) {
            MDC.put("finding", "finding=" + finding.id());
            try {
                grid.openFinding(repo, finding);
                Decision decision = PolicyEvaluator.evaluate(policy, finding);
                LOG.debug("Rules {} chose {}", decision.ruleLines(), decision.commands());
                PolicyGate.Gated gated =
                        PolicyGate.gate(
                                decision,
                                Optional.ofNullable(analysis.assessments().get(finding.id())));
                if (!gated.blocked().isEmpty()) {
                    executor.auditBlocked(
                            decision, finding, record.id(), gated.blocked(), gated.proposal());
                }
                executor.execute(gated.decision(), finding, record.id());
            } finally {
                MDC.remove("finding");
            }
        }
    }
}
