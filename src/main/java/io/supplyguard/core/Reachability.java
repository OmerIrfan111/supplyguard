package io.supplyguard.core;

/** Whether the project uses the vulnerable code (FR-8). */
public enum Reachability {
    /** The vulnerable function is referenced. */
    REACHABLE,
    /** Static evidence shows it is unused. */
    NOT_REACHABLE,
    /** Neither could be shown. */
    UNKNOWN
}
