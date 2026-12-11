package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Severity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * T6.6, FR-6. One flaw reported by two sources becomes one advisory. Partitions. overlap: same id,
 * id equals other's alias, chain through a third, none; package: same, different; fields: union of
 * ranges and functions, highest score and label, latest update.
 */
@Tag("blackbox")
class AdvisoryMergerTest {
    private static Advisory adv(
            String id,
            Set<String> aliases,
            String pkg,
            String range,
            double cvss,
            Severity label,
            String day) {
        return new Advisory(
                id,
                aliases,
                Ecosystem.NPM,
                pkg,
                List.of(range),
                List.of(),
                Set.of(id.startsWith("GHSA") ? "template" : "merge"),
                OptionalDouble.of(cvss),
                Optional.of(label),
                "summary of " + id,
                Instant.parse(day + "T00:00:00Z"));
    }

    @Test
    void t66_sameFlawFromTwoSourcesIsMerged() {
        Advisory ghsa =
                adv(
                        "GHSA-35jh-r3h4-6jhm",
                        Set.of("CVE-2021-23337"),
                        "lodash",
                        "<4.17.21",
                        7.2,
                        Severity.HIGH,
                        "2026-12-01");
        Advisory nvd =
                adv(
                        "CVE-2021-23337",
                        Set.of(),
                        "lodash",
                        "<=4.17.20",
                        8.1,
                        Severity.HIGH,
                        "2026-12-05");
        List<Advisory> merged = AdvisoryMerger.merge(List.of(ghsa, nvd));
        assertEquals(1, merged.size());
        Advisory m = merged.get(0);
        assertEquals("GHSA-35jh-r3h4-6jhm", m.id());
        assertEquals(Set.of("CVE-2021-23337"), m.aliases());
        assertEquals(List.of("<4.17.21", "<=4.17.20"), m.affectedRanges());
        assertEquals(Set.of("template", "merge"), m.vulnerableFunctions());
        assertEquals(8.1, m.cvss().getAsDouble());
        assertEquals(Instant.parse("2026-12-05T00:00:00Z"), m.updated());
    }

    @Test
    void t66_chainsAreJoinedAndUnrelatedStaySeparate() {
        Advisory a =
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Set.of("CVE-2026-0001"),
                        "lodash",
                        "<1",
                        5,
                        Severity.MEDIUM,
                        "2026-12-01");
        Advisory b =
                adv(
                        "CVE-2026-0001",
                        Set.of("OSV-1"),
                        "lodash",
                        "<2",
                        6,
                        Severity.MEDIUM,
                        "2026-12-01");
        Advisory c = adv("OSV-1", Set.of(), "lodash", "<3", 4, Severity.CRITICAL, "2026-12-01");
        Advisory other =
                adv("CVE-2026-0001", Set.of(), "minimist", "<1", 5, Severity.LOW, "2026-12-01");
        Advisory unrelated =
                adv("GHSA-bbbb-bbbb-bbbb", Set.of(), "lodash", "<9", 5, Severity.LOW, "2026-12-01");
        List<Advisory> merged = AdvisoryMerger.merge(List.of(a, b, c, other, unrelated));
        assertEquals(3, merged.size());
        Advisory joined =
                merged.stream()
                        .filter(x -> x.id().equals("GHSA-aaaa-aaaa-aaaa"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(Set.of("CVE-2026-0001", "OSV-1"), joined.aliases());
        assertEquals(Optional.of(Severity.CRITICAL), joined.label());
        assertEquals(3, joined.affectedRanges().size());
    }

    @Test
    void t66_mergingIsIdempotent() {
        Advisory a =
                adv(
                        "GHSA-aaaa-aaaa-aaaa",
                        Set.of(),
                        "lodash",
                        "<1",
                        5,
                        Severity.MEDIUM,
                        "2026-12-01");
        assertEquals(List.of(a), AdvisoryMerger.merge(List.of(a, a)));
        assertEquals(List.of(), AdvisoryMerger.merge(List.of()));
    }
}
