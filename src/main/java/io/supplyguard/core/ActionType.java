package io.supplyguard.core;

/** Kind of action the agent can take. */
public enum ActionType {
    /** Open a pull request that upgrades the package. */
    OPEN_FIX_PR,
    /** Open an issue. */
    OPEN_TICKET,
    /** Notify people. */
    SEND_ALERT,
    /** Only record the finding. */
    WRITE_LOG
}
