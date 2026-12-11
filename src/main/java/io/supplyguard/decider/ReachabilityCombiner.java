package io.supplyguard.decider;

import io.supplyguard.analyzer.ReachabilityAnalyzer;
import io.supplyguard.core.Reachability;
import io.supplyguard.llm.Assessment;
import java.util.Optional;

/**
 * Joins the static verdict and the model's opinion into the reachability the policy sees (FR-8,
 * FR-9). Static analysis wins whenever it is sure. The model is consulted only for UNKNOWN, and it
 * can only raise it to REACHABLE (with verified evidence), never lower it.
 *
 * <p>For a transitive dependency, "never imported" is not proof of safety, because another library
 * may call the vulnerable function. That case becomes UNKNOWN.
 */
public final class ReachabilityCombiner {
    private ReachabilityCombiner() {}

    /**
     * Combines the verdicts.
     *
     * @param analysis the static verdict
     * @param direct whether the project declares the dependency itself
     * @param model the model's verified opinion, if it was asked
     * @return the reachability for the policy
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures the result is NOT_REACHABLE only if static analysis said so
     */
    public static Reachability combine(
            ReachabilityAnalyzer.Result analysis, boolean direct, Optional<Assessment> model) {
        return switch (analysis.reachability()) {
            case REACHABLE -> Reachability.REACHABLE;
            case NOT_REACHABLE ->
                    direct || analysis.imported()
                            ? Reachability.NOT_REACHABLE
                            : Reachability.UNKNOWN;
            case UNKNOWN -> model.map(Assessment::reachability).orElse(Reachability.UNKNOWN);
        };
    }
}
