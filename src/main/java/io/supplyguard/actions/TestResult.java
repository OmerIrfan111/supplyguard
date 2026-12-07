package io.supplyguard.actions;

import java.time.Duration;
import java.util.Objects;

/**
 * Result of running a project's tests. Immutable.
 *
 * @param exitCode exit status of the test command
 * @param timedOut whether the time limit stopped it
 * @param output untrusted output text
 * @param duration how long it ran
 */
public record TestResult(int exitCode, boolean timedOut, String output, Duration duration) {
    /**
     * Validates.
     *
     * @param exitCode exit status
     * @param timedOut whether time ran out
     * @param output output text
     * @param duration running time
     * @throws NullPointerException if output or duration is null
     * @throws IllegalArgumentException if duration is negative
     * @requires true
     * @ensures duration() is not negative
     */
    public TestResult {
        Objects.requireNonNull(output, "output");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration must not be negative");
        }
    }

    /**
     * Tells whether the tests passed.
     *
     * @return true exactly when the command finished in time with status 0
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean passed() {
        return !timedOut && exitCode == 0;
    }
}
