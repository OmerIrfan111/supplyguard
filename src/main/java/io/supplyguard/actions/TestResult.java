package io.supplyguard.actions;

import java.time.Duration;

public record TestResult(int exitCode, boolean timedOut, String output, Duration duration) {
    public boolean passed() {
        throw new UnsupportedOperationException();
    }
}
