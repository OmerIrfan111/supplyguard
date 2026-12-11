package io.supplyguard.core;

/**
 * An action the policy chose for a finding. The four implementations are the whole command
 * hierarchy; there is deliberately no merge or push command.
 */
public sealed interface Command permits OpenFixPr, OpenTicket, SendAlert, WriteLog {
    /**
     * Identifies the finding acted on.
     *
     * @return the finding identifier, not blank
     * @requires true
     * @ensures the same value on every call
     */
    String findingId();

    /**
     * Tells which kind of action this is.
     *
     * @return the kind
     * @requires true
     * @ensures the same value on every call
     */
    ActionType type();

    /**
     * Names this action so that it is not performed twice (FR-22).
     *
     * @return a key that is equal for equal commands and different otherwise
     * @requires true
     * @ensures nothing is mutated
     */
    default String actionKey() {
        return type() + ":" + findingId();
    }
}
