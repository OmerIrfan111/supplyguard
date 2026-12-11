package io.supplyguard.notifier;

import io.supplyguard.core.Channel;
import io.supplyguard.store.Outbox;
import java.util.Objects;

/**
 * A notifier that only stores messages in the {@link Outbox}; {@link OutboxDispatcher} delivers
 * them later. The pipeline therefore never waits on, or fails because of, a chat service (T8.4).
 * Thread-safe because the outbox is.
 */
public final class OutboxNotifier implements Notifier {
    private final Outbox outbox;

    /**
     * Creates the notifier.
     *
     * @param outbox where messages wait
     * @throws NullPointerException if outbox is null
     * @requires true
     * @ensures nothing is stored yet
     */
    public OutboxNotifier(Outbox outbox) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Notifier}
     * @ensures the message is stored once per key and channel; nothing is delivered here
     */
    @Override
    public void send(Channel channel, Message message) {
        outbox.add(channel, message);
    }
}
