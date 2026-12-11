package io.supplyguard.intake;

import io.supplyguard.analyzer.AdvisoryMerger;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Checks;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import io.supplyguard.store.Watermarks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Polls one advisory feed (FR-6, NFR-5). Each poll asks for changes since the stored watermark,
 * retrying with exponential back-off (1, 2, 4 ... seconds, at most five minutes) and honouring the
 * wait a rate-limited service asks for. It delivers the merged advisories first and only then moves
 * the watermark, so a crash between the two re-delivers instead of losing advisories; downstream
 * de-duplication absorbs the repeat.
 *
 * <p>Thread safety: meant to be run by one scheduler thread; its fields are immutable and the
 * watermark store is thread-safe.
 */
public final class FeedPollerAgent {
    private static final Logger LOG = LoggerFactory.getLogger(FeedPollerAgent.class);
    private static final Duration BASE = Duration.ofSeconds(1);
    private static final Duration CAP = Duration.ofMinutes(5);

    /** Waits; tests replace it so no real time passes. */
    @FunctionalInterface
    public interface Sleeper {
        /**
         * Waits.
         *
         * @param duration how long
         * @throws InterruptedException if the thread is interrupted
         * @requires duration is not negative
         * @ensures about duration has passed, unless interrupted
         */
        void sleep(Duration duration) throws InterruptedException;
    }

    /**
     * How a poll went.
     *
     * @param ok whether the feed was read
     * @param attempts calls made
     * @param advisories advisories delivered after merging
     * @param watermark the watermark after the poll
     */
    public record PollResult(
            boolean ok, int attempts, int advisories, Optional<Instant> watermark) {}

    private final String feed;
    private final AdvisorySource source;
    private final Watermarks marks;
    private final Consumer<List<Advisory>> sink;
    private final Sleeper sleeper;
    private final int maxAttempts;
    private final Instant initial;

    /**
     * Creates the poller.
     *
     * @param feed name under which the watermark is stored
     * @param source the feed
     * @param marks watermark store
     * @param sink receives each batch of merged advisories
     * @param sleeper waits between attempts
     * @param maxAttempts calls per poll before giving up
     * @param initial where to start when no watermark is stored
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if feed is blank or maxAttempts is below 1
     * @requires true
     * @ensures nothing is fetched until pollOnce is called
     */
    public FeedPollerAgent(
            String feed,
            AdvisorySource source,
            Watermarks marks,
            Consumer<List<Advisory>> sink,
            Sleeper sleeper,
            int maxAttempts,
            Instant initial) {
        this.feed = Checks.text(feed, "feed");
        this.source = Objects.requireNonNull(source, "source");
        this.marks = Objects.requireNonNull(marks, "marks");
        this.sink = Objects.requireNonNull(sink, "sink");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        this.maxAttempts = maxAttempts;
        this.initial = Objects.requireNonNull(initial, "initial");
    }

    /**
     * Polls once.
     *
     * @return what happened; failures are reported here, not thrown
     * @throws RuntimeException if the sink fails; the watermark is then unchanged
     * @requires no other thread polls the same feed
     * @ensures the watermark moved forward only if the sink accepted the batch
     */
    public PollResult pollOnce() {
        Instant since = marks.get(feed).orElse(initial);
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Duration wait;
            try {
                List<Advisory> merged = AdvisoryMerger.merge(source.fetchChanges(since));
                sink.accept(merged);
                merged.stream()
                        .map(Advisory::updated)
                        .max(Instant::compareTo)
                        .ifPresent(t -> marks.advance(feed, t));
                return new PollResult(true, attempt, merged.size(), marks.get(feed));
            } catch (RateLimitedException e) {
                wait = max(e.waitTime(), backoff(attempt));
                LOG.warn("Feed {} rate limited on attempt {}", feed, attempt);
            } catch (ServiceException e) {
                wait = backoff(attempt);
                LOG.warn("Feed {} failed on attempt {}: {}", feed, attempt, e.getMessage());
            }
            if (attempt < maxAttempts) {
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new PollResult(false, attempt, 0, marks.get(feed));
                }
            }
        }
        return new PollResult(false, maxAttempts, 0, marks.get(feed));
    }

    private static Duration backoff(int attempt) {
        Duration d = BASE.multipliedBy(1L << Math.min(attempt - 1, 20));
        return d.compareTo(CAP) > 0 ? CAP : d;
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }
}
