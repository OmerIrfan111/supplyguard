package io.supplyguard.notifier;

import io.supplyguard.core.Severity;

public record Message(String dedupKey, Severity severity, String subject, String body) {}
