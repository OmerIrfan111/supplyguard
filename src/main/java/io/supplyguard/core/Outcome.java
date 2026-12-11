package io.supplyguard.core;

/** How an action ended. */
public enum Outcome {
    /** Done. */
    SUCCEEDED,
    /** Attempted and failed. */
    FAILED,
    /** Refused because the policy does not allow it. */
    BLOCKED,
    /** Skipped because it was already done. */
    DUPLICATE
}
