package io.supplyguard.llm;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A model's untrusted opinion about a finding. Immutable. It cannot say "not reachable", so a model
 * can never lower the risk of a finding.
 *
 * @param reachability REACHABLE or UNKNOWN
 * @param evidence the line the model cites
 * @param proposedActions actions it suggests; the policy gate may block them
 * @param explanation its reasoning, to be cleaned before publication
 */
public record Assessment(
        Reachability reachability,
        Optional<Evidence> evidence,
        Set<ActionType> proposedActions,
        String explanation) {
    /**
     * Validates and copies.
     *
     * @param reachability REACHABLE or UNKNOWN
     * @param evidence cited line
     * @param proposedActions suggested actions
     * @param explanation reasoning
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if reachability is NOT_REACHABLE, or REACHABLE without
     *     evidence
     * @requires true
     * @ensures reachability() is never NOT_REACHABLE
     */
    public Assessment {
        Objects.requireNonNull(reachability, "reachability");
        Objects.requireNonNull(evidence, "evidence");
        proposedActions = Set.copyOf(proposedActions);
        Objects.requireNonNull(explanation, "explanation");
        if (reachability == Reachability.NOT_REACHABLE) {
            throw new IllegalArgumentException("A model may not declare a finding unreachable");
        }
        if (reachability == Reachability.REACHABLE && evidence.isEmpty()) {
            throw new IllegalArgumentException("A reachable claim must cite a line");
        }
    }
}
