package io.supplyguard.core;

public sealed interface Command permits OpenFixPr, OpenTicket, SendAlert, WriteLog {
    String findingId();

    ActionType type();

    default String actionKey() {
        throw new UnsupportedOperationException();
    }
}
