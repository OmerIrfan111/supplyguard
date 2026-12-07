package io.supplyguard.core;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

public record Secrets(Map<String, String> values) {
    public static Secrets load(Map<String, String> env, Collection<String> required) {
        throw new UnsupportedOperationException();
    }

    public Optional<String> get(String name) {
        throw new UnsupportedOperationException();
    }
}
