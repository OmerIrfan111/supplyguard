package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. version: inside a range, at the fixed version, below all ranges; package: same,
 * different, same after name normalisation; ecosystem: same, different; range text: valid,
 * unparsable; fixed versions: none, several. Boundary values: the fixed version itself.
 */
@Tag("blackbox")
class AdvisoryMatcherTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private static Dependency py(String name, String version) {
        return new Dependency(Ecosystem.PYPI, name, version, true, Optional.empty());
    }

    private static Advisory advisory(
            Ecosystem eco, String pkg, List<String> ranges, List<String> fixed, double score) {
        return new Advisory(
                "GHSA-cfgh-jmpq-rvwx",
                Set.of(),
                eco,
                pkg,
                ranges,
                fixed,
                Set.of(),
                OptionalDouble.of(score),
                Optional.empty(),
                "",
                NOW);
    }

    private static List<Finding> match(Dependency dep, Advisory adv) {
        return AdvisoryMatcher.match("me/demo", List.of(dep), List.of(adv));
    }

    @Test
    void fr6_affectedVersionGivesOneFindingWithFixAndSeverity() {
        List<Finding> findings =
                match(
                        py("pyyaml", "5.3"),
                        advisory(
                                Ecosystem.PYPI,
                                "pyyaml",
                                List.of("<5.4"),
                                List.of("5.4", "6.0"),
                                9.8));
        assertEquals(1, findings.size());
        Finding f = findings.get(0);
        assertEquals("me/demo", f.repo());
        assertEquals("GHSA-cfgh-jmpq-rvwx", f.advisoryId());
        assertEquals(Severity.CRITICAL, f.severity());
        assertEquals(Reachability.UNKNOWN, f.reachability());
        assertEquals(Optional.of("5.4"), f.fixedVersion());
        assertEquals("me/demo|GHSA-cfgh-jmpq-rvwx|pyyaml@5.3", f.id());
    }

    @Test
    void fr6_fixedVersionAndOlderOutOfRangeAreNotFindings() {
        Advisory adv =
                advisory(Ecosystem.PYPI, "pyyaml", List.of(">=5.0,<5.4"), List.of("5.4"), 7.5);
        assertEquals(List.of(), match(py("pyyaml", "5.4"), adv));
        assertEquals(List.of(), match(py("pyyaml", "4.9"), adv));
    }

    @Test
    void fr6_otherPackageOrEcosystemDoesNotMatch() {
        assertEquals(
                List.of(),
                match(
                        py("flask", "1.0"),
                        advisory(Ecosystem.PYPI, "pyyaml", List.of("<9"), List.of(), 5)));
        assertEquals(
                List.of(),
                match(
                        py("pyyaml", "1.0"),
                        advisory(Ecosystem.NPM, "pyyaml", List.of("<9.0.0"), List.of(), 5)));
    }

    @Test
    void fr6_pypiNamesAreComparedAfterNormalisation() {
        Advisory adv = advisory(Ecosystem.PYPI, "Typing_Extensions", List.of("<4.0"), List.of(), 5);
        assertEquals(1, match(py("typing-extensions", "3.7"), adv).size());
    }

    @Test
    void fr6_noFixedVersionLeavesItEmpty() {
        assertEquals(
                Optional.empty(),
                match(py("a", "1.0"), advisory(Ecosystem.PYPI, "a", List.of("<2"), List.of(), 5))
                        .get(0)
                        .fixedVersion());
    }

    @Test
    void fr6_unparsableRangeOrVersionIsSkippedNotFatal() {
        Advisory bad = advisory(Ecosystem.PYPI, "a", List.of("every version"), List.of(), 5);
        assertDoesNotThrow(() -> match(py("a", "1.0"), bad));
        assertEquals(List.of(), match(py("a", "1.0"), bad));
        Advisory ok = advisory(Ecosystem.PYPI, "a", List.of("<2"), List.of(), 5);
        assertEquals(List.of(), match(py("a", "not-a-version"), ok));
    }
}
