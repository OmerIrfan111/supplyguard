package io.supplyguard.core;

import java.util.Collection;
import java.util.Map;

public final class Redactor {
    public Redactor(Collection<String> secrets) {}

    public static Redactor fromEnvironment(Map<String, String> env) {
        throw new UnsupportedOperationException();
    }

    public String redact(String text) {
        throw new UnsupportedOperationException();
    }
}
