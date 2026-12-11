package io.supplyguard.core;

import java.util.Objects;

/**
 * Notify people about a finding.
 *
 * @param findingId the finding acted on
 * @param channel where to send it
 */
public record SendAlert(String findingId, Channel channel) implements Command {
    /**
     * Validates.
     *
     * @param findingId the finding acted on
     * @param channel where to send it
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if findingId is blank
     * @requires true
     * @ensures findingId() is not blank
     */
    public SendAlert {
        Checks.text(findingId, "findingId");
        Objects.requireNonNull(channel, "channel");
    }

    /**
     * Tells which kind of action this is.
     *
     * @return {@link ActionType#SEND_ALERT}
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public ActionType type() {
        return ActionType.SEND_ALERT;
    }

    /**
     * Names this alert; each channel is a separate action.
     *
     * @return a key that includes the channel
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public String actionKey() {
        return type() + ":" + findingId + ":" + channel;
    }
}
