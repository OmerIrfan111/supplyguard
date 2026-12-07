package io.supplyguard.core;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * One record from the live input stream. Immutable.
 *
 * @param id unique identifier of the record
 * @param type what happened
 * @param repo repository it concerns, as owner/name
 * @param attributes further facts, such as the commit
 * @param receivedAt when it arrived
 */
public record TelemetryRecord(
        String id,
        EventType type,
        String repo,
        Map<String, String> attributes,
        Instant receivedAt) {
    /**
     * Validates and copies.
     *
     * @param id unique identifier of the record
     * @param type what happened
     * @param repo repository it concerns
     * @param attributes further facts
     * @param receivedAt when it arrived
     * @throws NullPointerException if an argument, key or value is null
     * @throws IllegalArgumentException if id is blank or repo is not owner/name
     * @requires true
     * @ensures later changes to attributes do not affect this record
     */
    public TelemetryRecord {
        Checks.text(id, "id");
        Objects.requireNonNull(type, "type");
        Checks.repository(repo);
        attributes = Map.copyOf(attributes);
        Objects.requireNonNull(receivedAt, "receivedAt");
    }
}
