package io.supplyguard.core;

import java.time.Duration;
import java.util.Objects;

/** An outside service asked us to slow down, saying how long to wait. */
public final class RateLimitedException extends ServiceException {
    private static final long serialVersionUID = 1L;

    /** How long to wait. */
    private final Duration delay;

    /**
     * Creates the exception.
     *
     * @param message what was limited
     * @param wait how long the service asked us to wait
     * @throws NullPointerException if wait is null
     * @requires wait is not negative
     * @ensures waitTime() is wait
     */
    public RateLimitedException(String message, Duration wait) {
        super(message, null);
        this.delay = Objects.requireNonNull(wait, "wait");
    }

    /**
     * Reads the wait a service asked for: {@code retry-after} in seconds, else {@code
     * x-ratelimit-reset} as epoch seconds, else one minute. The result is capped at one hour so a
     * hostile header cannot stall the agent.
     *
     * @param message what was limited
     * @param response the limiting response
     * @param now the current time
     * @return the exception to throw
     * @requires no argument is null
     * @ensures the wait is between zero and one hour
     */
    public static RateLimitedException from(
            String message, HttpTransport.Response response, java.time.Instant now) {
        Duration wait = DEFAULT_WAIT;
        try {
            var retry = response.header("retry-after");
            var reset = response.header("x-ratelimit-reset");
            if (retry.isPresent()) {
                wait = Duration.ofSeconds(Long.parseLong(retry.get().strip()));
            } else if (reset.isPresent()) {
                wait =
                        Duration.between(
                                now,
                                java.time.Instant.ofEpochSecond(
                                        Long.parseLong(reset.get().strip())));
            }
        } catch (NumberFormatException | java.time.DateTimeException | ArithmeticException e) {
            wait = DEFAULT_WAIT;
        }
        if (wait.isNegative()) {
            wait = Duration.ZERO;
        }
        if (wait.compareTo(MAX_WAIT) > 0) {
            wait = MAX_WAIT;
        }
        return new RateLimitedException(message, wait);
    }

    private static final Duration DEFAULT_WAIT = Duration.ofMinutes(1);
    private static final Duration MAX_WAIT = Duration.ofHours(1);

    /**
     * Tells how long to wait before trying again.
     *
     * @return the wait
     * @requires true
     * @ensures nothing is mutated
     */
    public Duration waitTime() {
        return delay;
    }
}
