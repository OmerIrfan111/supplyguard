package io.supplyguard.core;

import java.util.Objects;
import java.util.Optional;

/**
 * How one command ended. Immutable.
 *
 * @param command the command performed
 * @param outcome how it ended
 * @param url address of what was created, if anything
 * @param detail explanation for people (NFR-9)
 */
public record ActionResult(Command command, Outcome outcome, Optional<String> url, String detail) {
    /**
     * Validates.
     *
     * @param command the command performed
     * @param outcome how it ended
     * @param url address of what was created
     * @param detail explanation
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if url does not use HTTPS
     * @requires true
     * @ensures a present url() starts with https://
     */
    public ActionResult {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(detail, "detail");
        if (url.isPresent() && !url.get().startsWith("https://")) {
            throw new IllegalArgumentException("url must use HTTPS");
        }
    }
}
