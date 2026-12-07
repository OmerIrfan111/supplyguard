package io.supplyguard.core;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * One log entry about an event. Immutable.
 *
 * @param eventId the event concerned
 * @param time when it happened
 * @param message what happened
 * @param details named values such as a finding identifier
 */
public record EventLog(String eventId, Instant time, String message, Map<String, String> details) {
    /**
     * Validates and copies.
     *
     * @param eventId the event concerned
     * @param time when it happened
     * @param message what happened
     * @param details named values
     * @throws NullPointerException if an argument, key or value is null
     * @throws IllegalArgumentException if eventId or message is blank
     * @requires true
     * @ensures later changes to details do not affect this record
     */
    public EventLog {
        Checks.text(eventId, "eventId");
        Objects.requireNonNull(time, "time");
        Checks.text(message, "message");
        details = Map.copyOf(details);
    }
}
