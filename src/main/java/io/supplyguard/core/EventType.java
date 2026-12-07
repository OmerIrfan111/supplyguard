package io.supplyguard.core;

/** Kind of incoming record. */
public enum EventType {
    /** Commits were pushed. */
    PUSH,
    /** A pull request changed. */
    PULL_REQUEST,
    /** An advisory was published or updated. */
    ADVISORY
}
