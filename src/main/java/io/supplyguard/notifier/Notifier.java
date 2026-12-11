package io.supplyguard.notifier;

import io.supplyguard.core.Channel;
import io.supplyguard.core.ServiceException;

/** Delivers messages to people. Implementations must be safe for use by many threads. */
public interface Notifier {
    /**
     * Sends one message.
     *
     * @param channel where to send it
     * @param message what to send
     * @throws ServiceException if delivery fails; the caller may retry
     * @requires no argument is null
     * @ensures on normal return the channel has accepted the message
     */
    void send(Channel channel, Message message);
}
