package io.supplyguard.sim;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * Generates a repeatable stream of push, pull request and advisory records (FR-21). The same seed
 * always gives the same records in the same order. About one record in twenty repeats an earlier
 * one, as webhooks are sometimes delivered twice.
 *
 * <p>Thread safety: not thread-safe; one producer thread uses it.
 */
public final class TelemetrySimulator {
    private static final int REPEAT_PERCENT = 5;
    private static final Duration STEP = Duration.ofSeconds(1);

    private final long seed;
    private final Random random;
    private final List<String> repos;
    private final List<Advisory> advisories;
    private final Instant start;
    private final List<TelemetryRecord> emitted = new ArrayList<>();

    /**
     * Creates a simulator.
     *
     * @param seed decides the whole stream
     * @param world the repositories and advisories to draw from
     * @param start the time of the first record
     * @throws NullPointerException if an object argument is null
     * @requires true
     * @ensures no record is generated yet
     */
    public TelemetrySimulator(long seed, SimulatedWorld world, Instant start) {
        this.seed = seed;
        this.random = new Random(seed);
        this.repos = Objects.requireNonNull(world, "world").repos();
        this.advisories = world.advisories();
        this.start = Objects.requireNonNull(start, "start");
    }

    /**
     * Generates the next record.
     *
     * @return a new record, or a repeat of an earlier one with a new arrival time
     * @requires true
     * @ensures the result depends only on the seed and how many records came before
     */
    public TelemetryRecord next() {
        int index = emitted.size();
        Instant at = start.plus(STEP.multipliedBy(index));
        TelemetryRecord record;
        if (index > 0 && random.nextInt(100) < REPEAT_PERCENT) {
            TelemetryRecord old = emitted.get(random.nextInt(index));
            record = new TelemetryRecord(old.id(), old.type(), old.repo(), old.attributes(), at);
        } else {
            record = fresh(index, at);
        }
        emitted.add(record);
        return record;
    }

    private TelemetryRecord fresh(int index, Instant at) {
        String id = "sim-" + seed + "-" + index;
        String repo = repos.get(random.nextInt(repos.size()));
        int kind = random.nextInt(10);
        if (kind < 5) {
            return new TelemetryRecord(id, EventType.PUSH, repo, Map.of("sha", sha()), at);
        }
        if (kind < 7) {
            String number = Integer.toString(1 + random.nextInt(200));
            return new TelemetryRecord(
                    id, EventType.PULL_REQUEST, repo, Map.of("number", number, "sha", sha()), at);
        }
        String advisory = advisories.get(random.nextInt(advisories.size())).id();
        return new TelemetryRecord(id, EventType.ADVISORY, repo, Map.of("advisory", advisory), at);
    }

    private String sha() {
        byte[] bytes = new byte[20];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * Generates several records.
     *
     * @param count how many
     * @return the next count records, in order, as an unmodifiable list
     * @throws IllegalArgumentException if count is negative
     * @requires true
     * @ensures equal to calling {@link #next} count times
     */
    public List<TelemetryRecord> take(int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative");
        }
        List<TelemetryRecord> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(next());
        }
        return List.copyOf(out);
    }
}
