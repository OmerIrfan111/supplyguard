package io.supplyguard.intake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.analyzer.GitHubAdvisorySource;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.ServiceException;
import io.supplyguard.store.Database;
import io.supplyguard.store.Watermarks;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T6.5, FR-6, NFR-5. Partitions. responses: 429 then 503 then 200, always failing, empty;
 * watermark: none, stored, advanced only after delivery; restart: watermark survives reopening the
 * database.
 */
@Tag("blackbox")
class FeedPollerAgentTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC);
    private static final Instant START = Instant.parse("2026-12-01T00:00:00Z");
    @TempDir Path dir;

    private static final String ONE =
            """
            [{"ghsa_id": "GHSA-35jh-r3h4-6jhm", "cve_id": "CVE-2021-23337", "identifiers": [],
              "summary": "s", "severity": "high", "updated_at": "2026-12-10T08:00:00Z",
              "cvss_severities": null,
              "vulnerabilities": [{"package": {"ecosystem": "npm", "name": "lodash"},
                "vulnerable_version_range": "< 4.17.21", "first_patched_version": "4.17.21",
                "vulnerable_functions": []}]}]
            """;

    @Test
    void t65_retriesThroughRateLimitAndOutageThenAdvancesTheWatermark() {
        Deque<HttpTransport.Response> replies = new ArrayDeque<>();
        replies.add(new HttpTransport.Response(429, Map.of("Retry-After", List.of("7")), "{}"));
        replies.add(new HttpTransport.Response(503, Map.of(), "down"));
        replies.add(new HttpTransport.Response(200, Map.of(), ONE));
        List<Duration> sleeps = new ArrayList<>();
        List<List<Advisory>> delivered = new ArrayList<>();
        try (Database db = Database.open(dir.resolve("f.db"), CLOCK)) {
            Watermarks marks = new Watermarks(db);
            FeedPollerAgent agent =
                    new FeedPollerAgent(
                            "github",
                            new GitHubAdvisorySource(
                                    r -> replies.removeFirst(), Optional.empty(), CLOCK),
                            marks,
                            delivered::add,
                            sleeps::add,
                            5,
                            START);
            FeedPollerAgent.PollResult result = agent.pollOnce();
            assertTrue(result.ok());
            assertEquals(3, result.attempts());
            assertEquals(List.of(Duration.ofSeconds(7), Duration.ofSeconds(2)), sleeps);
            assertEquals(1, delivered.get(0).size());
            assertEquals(Optional.of(Instant.parse("2026-12-10T08:00:00Z")), marks.get("github"));
        }
        try (Database db = Database.open(dir.resolve("f.db"), CLOCK)) {
            assertEquals(
                    Optional.of(Instant.parse("2026-12-10T08:00:00Z")),
                    new Watermarks(db).get("github"));
        }
    }

    @Test
    void t65_storedWatermarkIsUsedAndFailureLeavesItUnchanged() {
        List<Instant> asked = new ArrayList<>();
        AdvisorySource failing =
                new AdvisorySource() {
                    @Override
                    public List<Advisory> fetchChanges(Instant since) {
                        asked.add(since);
                        throw new ServiceException("down", null);
                    }

                    @Override
                    public List<Advisory> query(Collection<Dependency> dependencies) {
                        return List.of();
                    }
                };
        List<Duration> sleeps = new ArrayList<>();
        try (Database db = Database.open(dir.resolve("g.db"), CLOCK)) {
            Watermarks marks = new Watermarks(db);
            Instant mark = Instant.parse("2026-12-05T00:00:00Z");
            marks.advance("github", mark);
            List<List<Advisory>> delivered = new ArrayList<>();
            FeedPollerAgent agent =
                    new FeedPollerAgent(
                            "github", failing, marks, delivered::add, sleeps::add, 3, START);
            FeedPollerAgent.PollResult result = agent.pollOnce();
            assertFalse(result.ok());
            assertEquals(3, result.attempts());
            assertEquals(List.of(mark, mark, mark), asked);
            assertEquals(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2)), sleeps);
            assertTrue(delivered.isEmpty());
            assertEquals(Optional.of(mark), marks.get("github"));
        }
    }

    @Test
    void t65_watermarkNeverMovesBackward() {
        try (Database db = Database.open(dir.resolve("h.db"), CLOCK)) {
            Watermarks marks = new Watermarks(db);
            assertEquals(Optional.empty(), marks.get("github"));
            marks.advance("github", Instant.parse("2026-12-05T00:00:00Z"));
            marks.advance("github", Instant.parse("2026-12-01T00:00:00Z"));
            assertEquals(Optional.of(Instant.parse("2026-12-05T00:00:00Z")), marks.get("github"));
        }
    }
}
