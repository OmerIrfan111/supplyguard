package io.supplyguard.decider;

import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Turns a score and reachability into a severity (FR-9). Stateless, therefore thread-safe.
 *
 * <p>Bands: 9.0 to 10.0 critical, 7.0 to 8.9 high, 4.0 to 6.9 medium, below 4.0 low. A finding that
 * is not reachable is always low. The score comes from the advisory, else from NVD, else from the
 * advisory's severity word; with none of these the severity is medium and marked.
 */
public final class SeverityCalculator {
    private static final double CRITICAL_FROM = 9.0;
    private static final double HIGH_FROM = 7.0;
    private static final double MEDIUM_FROM = 4.0;
    private static final double MAX_SCORE = 10.0;

    /**
     * The outcome.
     *
     * @param severity the severity
     * @param scoreMissing true if no score or word was available and medium was assumed
     */
    public record Result(Severity severity, boolean scoreMissing) {
        /**
         * Validates.
         *
         * @param severity the severity
         * @param scoreMissing whether medium was assumed
         * @throws NullPointerException if severity is null
         * @requires true
         * @ensures severity() is not null
         */
        public Result {
            Objects.requireNonNull(severity, "severity");
        }
    }

    private SeverityCalculator() {}

    /**
     * Rates a finding.
     *
     * @param advisoryCvss score from the advisory
     * @param nvdCvss score from the National Vulnerability Database
     * @param label severity word from the advisory
     * @param reachability whether the flawed code is used
     * @return the severity and whether it was assumed
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if a present score is not a number from 0 to 10
     * @requires true
     * @ensures the result is LOW whenever reachability is NOT_REACHABLE
     */
    public static Result assess(
            OptionalDouble advisoryCvss,
            OptionalDouble nvdCvss,
            Optional<Severity> label,
            Reachability reachability) {
        Objects.requireNonNull(reachability, "reachability");
        OptionalDouble score = advisoryCvss.isPresent() ? advisoryCvss : nvdCvss;
        if (score.isPresent()) {
            double s = score.getAsDouble();
            if (!(s >= 0 && s <= MAX_SCORE)) {
                throw new IllegalArgumentException("score must be from 0 to 10");
            }
        }
        boolean missing = score.isEmpty() && label.isEmpty();
        Severity base;
        if (score.isPresent()) {
            base = band(score.getAsDouble());
        } else {
            base = label.orElse(Severity.MEDIUM);
        }
        return new Result(
                reachability == Reachability.NOT_REACHABLE ? Severity.LOW : base, missing);
    }

    private static Severity band(double score) {
        if (score >= CRITICAL_FROM) {
            return Severity.CRITICAL;
        }
        if (score >= HIGH_FROM) {
            return Severity.HIGH;
        }
        return score >= MEDIUM_FROM ? Severity.MEDIUM : Severity.LOW;
    }
}
