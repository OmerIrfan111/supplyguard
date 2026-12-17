package io.supplyguard.notifier;

import io.supplyguard.core.Channel;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.store.Outbox;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Delivers stored messages (NFR-5, T8.4). A failed delivery is retried after 1, 2, 4 ... minutes,
 * at most one hour, or after the wait a rate-limited service asked for. One failing channel does
 * not hold back the others. A channel with no deliverer keeps its messages until one is configured.
 *
 * <p>Thread safety: meant for one scheduler thread; the outbox is thread-safe.
 */
public final class OutboxDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(OutboxDispatcher.class);
    private static final int BATCH = 100;
    private static final Duration MAX_WAIT = Duration.ofHours(1);

    private final Outbox outbox;
    private final Map<Channel, Notifier> deliverers;
    private final Clock clock;

    /**
     * Creates the dispatcher.
     *
     * @param outbox where messages wait
     * @param deliverers the real notifier for each configured channel
     * @param clock current time
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is delivered yet
     */
    public OutboxDispatcher(Outbox outbox, Map<Channel, Notifier> deliverers, Clock clock) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.deliverers = Map.copyOf(deliverers);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Delivers every due message once.
     *
     * @return messages delivered in this call
     * @requires true
     * @ensures each delivered message is marked sent; each failure is rescheduled
     */
    public int deliverDue() {
        int delivered = 0;
        for (Outbox.Pending p : outbox.due(deliverers.keySet(), BATCH)) {
            Notifier n = deliverers.get(p.channel());
            assert n != null : "No deliverer for " + p.channel() + ": it would fill the batch";
            try {
                n.send(p.channel(), p.message());
                outbox.sent(p.id());
                delivered++;
            } catch (RuntimeException e) {
                Duration wait = Duration.ofMinutes(1L << Math.min(p.attempts(), 6));
                if (e instanceof RateLimitedException r && r.waitTime().compareTo(wait) > 0) {
                    wait = r.waitTime();
                }
                if (wait.compareTo(MAX_WAIT) > 0) {
                    wait = MAX_WAIT;
                }
                String error = e.getClass().getSimpleName();
                outbox.failed(p.id(), error, clock.instant().plus(wait));
                LOG.warn("Delivery to {} failed ({}); retry in {}", p.channel(), error, wait);
            }
        }
        return delivered;
    }
}
