package io.supplyguard.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.ActionResult;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Outcome;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Executes the commands of a decision exactly once each and audits every attempt (FR-19, FR-20).
 *
 * <p>For each command: if the ledger says it is already DONE, it is audited as DUPLICATE and not
 * performed. Otherwise it is recorded as STARTED, performed, marked DONE and audited as SUCCEEDED.
 * If the adapter throws, a FAILED row is audited, the ledger entry stays STARTED, and the exception
 * propagates so the queue retries the event; the retry performs the command again, which is why
 * adapters must be safe to call twice.
 *
 * <p>Thread safety: the executor has no mutable state of its own; the ledger and the audit store
 * are thread-safe. Two threads never execute the same action key at once, because action keys
 * contain the finding id, finding ids contain the repository, and the queue leases one event per
 * repository at a time.
 */
public final class CommandExecutor {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ActionLedger ledger;
    private final AuditStore audit;
    private final ActionAdapter adapter;
    private final Clock clock;

    /**
     * Creates an executor.
     *
     * @param ledger remembers which actions ran
     * @param audit receives one row per command
     * @param adapter performs commands
     * @param clock gives audit times
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is executed yet
     */
    public CommandExecutor(
            ActionLedger ledger, AuditStore audit, ActionAdapter adapter, Clock clock) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Executes every command of a decision, in order.
     *
     * @param decision what to do
     * @param finding what it is about
     * @param eventId the event that led to it
     * @return one result per command, in order
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if decision is not about finding
     * @throws RuntimeException from the adapter, after auditing the failure
     * @requires the caller holds the lease of an event of finding's repository
     * @ensures each command was performed at most once over all calls, unless an earlier attempt
     *     failed; one audit row per command handled
     */
    public List<ActionResult> execute(Decision decision, Finding finding, String eventId) {
        if (!decision.findingId().equals(finding.id())) {
            throw new IllegalArgumentException("The decision is about another finding");
        }
        String input = inputJson(finding);
        List<ActionResult> results = new ArrayList<>();
        for (Command command : decision.commands()) {
            String key = command.actionKey();
            boolean fresh = ledger.tryRecord(key, command.type());
            if (!fresh && ledger.state(key).orElseThrow() == ActionLedger.State.DONE) {
                ActionResult dup =
                        new ActionResult(
                                command, Outcome.DUPLICATE, ledger.url(key), "already done");
                record(dup, decision, finding, eventId, input);
                results.add(dup);
                continue;
            }
            ActionResult result;
            try {
                result = adapter.perform(command, finding, decision);
            } catch (RuntimeException e) {
                record(
                        new ActionResult(
                                command,
                                Outcome.FAILED,
                                Optional.empty(),
                                e.getClass().getSimpleName() + ": " + e.getMessage()),
                        decision,
                        finding,
                        eventId,
                        input);
                throw e;
            }
            if (result.outcome() == Outcome.SUCCEEDED) {
                ledger.markDone(key, result.url());
            }
            record(result, decision, finding, eventId, input);
            results.add(result);
        }
        return List.copyOf(results);
    }

    /**
     * Audits actions the model proposed but the policy did not choose, as BLOCKED (T6.2). Nothing
     * is performed.
     *
     * @param decision the policy's decision
     * @param finding what it is about
     * @param eventId the event that led to it
     * @param blocked the refused actions
     * @param proposal the cleaned model proposal
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if decision is not about finding
     * @requires proposal is already cleaned of active content
     * @ensures one BLOCKED audit row per blocked action; the ledger is unchanged
     */
    public void auditBlocked(
            Decision decision,
            Finding finding,
            String eventId,
            Set<ActionType> blocked,
            Optional<String> proposal) {
        if (!decision.findingId().equals(finding.id())) {
            throw new IllegalArgumentException("The decision is about another finding");
        }
        String input = inputJson(finding);
        for (ActionType type : new TreeSet<>(blocked)) {
            audit.append(
                    new AuditRecord(
                            clock.instant(),
                            eventId,
                            finding.repo(),
                            finding.id(),
                            input,
                            decision.policyHash(),
                            decision.ruleLines(),
                            proposal,
                            type,
                            Outcome.BLOCKED,
                            "proposed by the model, not allowed by the policy"));
        }
    }

    private void record(
            ActionResult result, Decision decision, Finding finding, String eventId, String input) {
        audit.append(
                new AuditRecord(
                        clock.instant(),
                        eventId,
                        finding.repo(),
                        finding.id(),
                        input,
                        decision.policyHash(),
                        decision.ruleLines(),
                        Optional.empty(),
                        result.command().type(),
                        result.outcome(),
                        result.detail() + result.url().map(u -> " " + u).orElse("")));
    }

    private static String inputJson(Finding f) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("advisory", f.advisoryId());
        facts.put("package", f.dependency().name());
        facts.put("version", f.dependency().version());
        facts.put("ecosystem", f.dependency().ecosystem().name());
        facts.put("direct", f.dependency().direct());
        facts.put("severity", f.severity().name());
        facts.put("reachability", f.reachability().name());
        facts.put("cvss", f.cvss().isPresent() ? f.cvss().getAsDouble() : null);
        facts.put("fixedVersion", f.fixedVersion().orElse(null));
        try {
            return JSON.writeValueAsString(facts);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A map of plain values always serializes", e);
        }
    }
}
