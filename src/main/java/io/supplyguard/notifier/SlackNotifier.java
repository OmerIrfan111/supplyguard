package io.supplyguard.notifier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.Channel;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Posts messages to a Slack incoming webhook (FR-18). The webhook address is a secret: it is never
 * logged, and the transport prints only scheme, host and path. Text is escaped as Slack requires
 * ({@code &}, {@code <}, {@code >}), so untrusted text cannot form links or mentions. Immutable.
 */
public final class SlackNotifier implements Notifier {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_TEXT = 3_500;

    private final HttpTransport transport;
    private final URI webhook;

    /**
     * Creates the notifier.
     *
     * @param transport sends requests
     * @param webhook the incoming webhook address, https://hooks.slack.com/...
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if webhook is not an HTTPS hooks.slack.com address
     * @requires true
     * @ensures nothing is sent yet
     */
    public SlackNotifier(HttpTransport transport, URI webhook) {
        this.transport = Objects.requireNonNull(transport, "transport");
        if (!"https".equals(webhook.getScheme()) || !"hooks.slack.com".equals(webhook.getHost())) {
            throw new IllegalArgumentException(
                    "The Slack webhook must be an https://hooks.slack.com address");
        }
        this.webhook = webhook;
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Notifier}; channel is SLACK
     * @ensures as stated by {@link Notifier}
     */
    @Override
    public void send(Channel channel, Message message) {
        if (channel != Channel.SLACK) {
            throw new IllegalArgumentException("SlackNotifier only sends to SLACK");
        }
        String text =
                "*["
                        + message.severity()
                        + "] "
                        + escape(message.subject())
                        + "*\n"
                        + escape(message.body());
        if (text.length() > MAX_TEXT) {
            text = text.substring(0, MAX_TEXT) + "...";
        }
        String body;
        try {
            body = JSON.writeValueAsString(Map.of("text", text));
        } catch (JsonProcessingException e) {
            throw new ServiceException("Cannot encode the Slack message", e);
        }
        HttpTransport.Response r =
                transport.send(
                        new HttpTransport.Request(
                                "POST",
                                webhook,
                                Map.of("Content-Type", "application/json"),
                                Optional.of(body)));
        if (r.status() == 429) {
            throw RateLimitedException.from("Slack rate limit reached", r, Instant.now());
        }
        if (!r.ok()) {
            throw new ServiceException("Slack returned status " + r.status(), null);
        }
    }

    static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Describes the notifier without its secret address.
     *
     * @return a fixed text
     * @requires true
     * @ensures the result contains no part of the webhook path
     */
    @Override
    public String toString() {
        return "SlackNotifier[hooks.slack.com]";
    }
}
