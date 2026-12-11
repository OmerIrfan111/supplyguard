package io.supplyguard.notifier;

import io.supplyguard.core.Checks;
import io.supplyguard.core.Severity;
import java.util.Objects;

/**
 * An alert or report ready to send. Immutable.
 *
 * @param dedupKey equal for messages that must not be sent twice
 * @param severity how urgent it is
 * @param subject short title
 * @param body what happened, why and which rule (NFR-9)
 */
public record Message(String dedupKey, Severity severity, String subject, String body) {
    /**
     * Validates.
     *
     * @param dedupKey duplicate key
     * @param severity urgency
     * @param subject title
     * @param body text
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if a text is blank
     * @requires body contains no secret
     * @ensures no text field is blank
     */
    public Message {
        Checks.text(dedupKey, "dedupKey");
        Objects.requireNonNull(severity, "severity");
        Checks.text(subject, "subject");
        Checks.text(body, "body");
    }
}
