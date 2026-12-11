package io.supplyguard.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.EventType;
import io.supplyguard.core.TelemetryRecord;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-21, T5.8 (generator part). Partitions: same seed, different seed; record kind push, pull
 * request, advisory; first delivery, repeated delivery. Boundary: zero records.
 */
@Tag("blackbox")
class TelemetrySimulatorTest {
    private static final Instant START = Instant.parse("2026-12-12T09:00:00Z");

    private static List<TelemetryRecord> run(long seed, int n) {
        return new TelemetrySimulator(seed, SimulatedWorld.demo(), START).take(n);
    }

    @Test
    void fr21_sameSeedGivesTheSameRecords() {
        assertEquals(run(42, 300), run(42, 300));
        assertNotEquals(run(42, 300), run(43, 300));
        assertEquals(List.of(), run(42, 0));
    }

    @Test
    void fr21_recordsCoverEveryKindAndOnlyKnownRepositoriesAndAdvisories() {
        SimulatedWorld world = SimulatedWorld.demo();
        List<TelemetryRecord> records = run(7, 500);
        assertEquals(
                Set.of(EventType.values()),
                records.stream().map(TelemetryRecord::type).collect(Collectors.toSet()));
        for (TelemetryRecord r : records) {
            assertTrue(world.repos().contains(r.repo()), r.repo());
            if (r.type() == EventType.ADVISORY) {
                assertTrue(world.advisory(r.attributes().get("advisory")).isPresent());
            } else {
                assertTrue(r.attributes().containsKey("sha"));
            }
        }
    }

    @Test
    void fr4_someRecordsAreDeliveredTwiceLikeRealWebhooks() {
        List<TelemetryRecord> records = run(42, 500);
        Set<String> ids = new HashSet<>();
        long repeats = records.stream().filter(r -> !ids.add(r.id())).count();
        assertTrue(repeats > 0 && repeats < 100, "repeats: " + repeats);
    }

    @Test
    void fr21_timesIncreaseFromTheStart() {
        List<TelemetryRecord> records = run(1, 50);
        assertEquals(START, records.get(0).receivedAt());
        for (int i = 1; i < records.size(); i++) {
            assertTrue(records.get(i).receivedAt().isAfter(records.get(i - 1).receivedAt()));
        }
    }
}
