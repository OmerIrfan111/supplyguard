package io.supplyguard.policy;

import java.util.Objects;
import java.util.Optional;

/**
 * One action written after THEN. Immutable. The position is not part of equality.
 *
 * @param kind which action
 * @param channel for an alert, the channel name as written; empty otherwise
 * @param line line of the action, or 0 if built in code
 * @param column column of the action, counted from 1, or 0 if built in code
 */
public record ActionSpec(Kind kind, Optional<String> channel, int line, int column) {
    /** The four actions of the language. */
    public enum Kind {
        /** {@code pr}: open a fix pull request. */
        PR,
        /** {@code ticket}: open an issue. */
        TICKET,
        /** {@code alert(channel)}: notify people. */
        ALERT,
        /** {@code log}: only record the finding. */
        LOG
    }

    /**
     * Validates.
     *
     * @param kind which action
     * @param channel the channel name for an alert
     * @param line line of the action, or 0
     * @param column column of the action, or 0
     * @throws NullPointerException if an object argument is null
     * @throws IllegalArgumentException if channel is present exactly when kind is not ALERT, or a
     *     position is negative
     * @requires true
     * @ensures channel() is present if and only if kind() is ALERT
     */
    public ActionSpec {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(channel, "channel");
        if ((kind == Kind.ALERT) != channel.isPresent()) {
            throw new IllegalArgumentException("Only an alert has a channel");
        }
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("Positions are not negative");
        }
    }

    /**
     * Compares kind and channel, ignoring the position.
     *
     * @param other any object
     * @return whether other is the same action
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof ActionSpec a && kind == a.kind && channel.equals(a.channel);
    }

    /**
     * Hashes kind and channel.
     *
     * @return a hash consistent with {@link #equals}
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public int hashCode() {
        return Objects.hash(kind, channel);
    }
}
