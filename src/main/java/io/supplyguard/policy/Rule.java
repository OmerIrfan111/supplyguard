package io.supplyguard.policy;

import java.util.List;
import java.util.Objects;

/**
 * One {@code IF condition THEN actions [CONTINUE]} rule. Immutable.
 *
 * @param line line of the rule's IF, counted from 1
 * @param column column of the rule's IF, counted from 1
 * @param condition when the rule matches
 * @param actions what to do, in written order
 * @param cont whether evaluation goes on to later rules after a match
 */
public record Rule(int line, int column, Expr condition, List<ActionSpec> actions, boolean cont) {
    /**
     * Validates and copies.
     *
     * @param line line of the IF
     * @param column column of the IF
     * @param condition when the rule matches
     * @param actions what to do
     * @param cont whether evaluation goes on after a match
     * @throws NullPointerException if an object argument or action is null
     * @throws IllegalArgumentException if a position is below 1 or there is no action
     * @requires true
     * @ensures actions() is an unmodifiable copy with at least one element
     */
    public Rule {
        Objects.requireNonNull(condition, "condition");
        actions = List.copyOf(actions);
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("Positions start at 1");
        }
        if (actions.isEmpty()) {
            throw new IllegalArgumentException("A rule has at least one action");
        }
    }
}
