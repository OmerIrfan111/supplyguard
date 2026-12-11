package io.supplyguard.decider;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
import io.supplyguard.core.TextSanitizer;
import io.supplyguard.llm.Assessment;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Keeps the model in an advisory role (FR-10, NFR-3). The policy's decision is final: the gate
 * never adds a command, and every action the model proposed that the policy did not choose is
 * reported as blocked, so the caller can audit it.
 */
public final class PolicyGate {
    /** Longest proposal text kept in the audit log. */
    static final int MAX_PROPOSAL_CHARS = 2_000;

    private PolicyGate() {}

    /**
     * The decision to execute and what was refused.
     *
     * @param decision the policy's decision, unchanged
     * @param blocked proposed actions the policy did not choose
     * @param proposal the cleaned model explanation and proposed actions, if the model was asked
     */
    public record Gated(Decision decision, Set<ActionType> blocked, Optional<String> proposal) {
        /**
         * Validates and copies.
         *
         * @param decision the decision
         * @param blocked refused actions
         * @param proposal model proposal text
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures blocked() is unmodifiable
         */
        public Gated {
            Objects.requireNonNull(decision, "decision");
            blocked = Set.copyOf(blocked);
            Objects.requireNonNull(proposal, "proposal");
        }
    }

    /**
     * Compares the model's proposal with the policy's decision.
     *
     * @param decision what the policy chose
     * @param assessment the model's opinion, if it was asked
     * @return the unchanged decision, the blocked actions and the cleaned proposal
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures result.decision() equals decision; no blocked action is in decision
     */
    public static Gated gate(Decision decision, Optional<Assessment> assessment) {
        Objects.requireNonNull(decision, "decision");
        if (assessment.isEmpty()) {
            return new Gated(decision, Set.of(), Optional.empty());
        }
        Set<ActionType> chosen = EnumSet.noneOf(ActionType.class);
        for (Command c : decision.commands()) {
            chosen.add(c.type());
        }
        Set<ActionType> blocked = EnumSet.noneOf(ActionType.class);
        blocked.addAll(assessment.get().proposedActions());
        blocked.removeAll(chosen);
        String text =
                "proposed "
                        + assessment.get().proposedActions().stream().sorted().toList()
                        + ": "
                        + assessment.get().explanation();
        return new Gated(
                decision, blocked, Optional.of(TextSanitizer.clean(text, MAX_PROPOSAL_CHARS)));
    }
}
