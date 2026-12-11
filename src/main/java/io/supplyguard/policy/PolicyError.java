package io.supplyguard.policy;

import io.supplyguard.core.Checks;

/**
 * A problem found in policy text (DSL-3). Immutable.
 *
 * @param line the line, counted from 1
 * @param column the column, counted from 1
 * @param message what is wrong, in plain words
 */
public record PolicyError(int line, int column, String message) implements Comparable<PolicyError> {
    /**
     * Validates.
     *
     * @param line the line
     * @param column the column
     * @param message what is wrong
     * @throws IllegalArgumentException if a position is below 1 or message is blank
     * @requires true
     * @ensures line() and column() are at least 1
     */
    public PolicyError {
        Checks.text(message, "message");
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("Positions start at 1");
        }
    }

    /**
     * Orders errors by position.
     *
     * @param other another error
     * @return negative, zero or positive as this error comes before, with or after other
     * @requires other is not null
     * @ensures nothing is mutated
     */
    @Override
    public int compareTo(PolicyError other) {
        int byLine = Integer.compare(line, other.line);
        return byLine != 0 ? byLine : Integer.compare(column, other.column);
    }

    /**
     * Prints the error as {@code line:column: message}.
     *
     * @return the printed error
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public String toString() {
        return line + ":" + column + ": " + message;
    }
}
