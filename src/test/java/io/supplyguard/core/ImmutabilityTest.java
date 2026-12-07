package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. collection kind: map, set, list; attack: change the input after construction, change
 * the returned collection.
 */
@Tag("blackbox")
class ImmutabilityTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void nfr6_telemetryAttributesAreCopiedAndReadOnly() {
        Map<String, String> attributes = new HashMap<>(Map.of("sha", "abc"));
        TelemetryRecord record =
                new TelemetryRecord("e1", EventType.PUSH, "me/demo", attributes, NOW);
        attributes.put("sha", "changed");
        assertEquals(Map.of("sha", "abc"), record.attributes());
        assertThrows(UnsupportedOperationException.class, () -> record.attributes().clear());
    }

    @Test
    void nfr6_eventLogDetailsAreCopiedAndReadOnly() {
        Map<String, String> details = new HashMap<>(Map.of("k", "v"));
        EventLog log = new EventLog("e1", NOW, "queued", details);
        details.clear();
        assertEquals(Map.of("k", "v"), log.details());
        assertThrows(UnsupportedOperationException.class, () -> log.details().put("x", "y"));
    }

    @Test
    void nfr6_everyAdvisoryCollectionIsCopiedAndReadOnly() {
        Set<String> aliases = new HashSet<>(Set.of("CVE-2026-1"));
        List<String> ranges = new ArrayList<>(List.of("<2.0"));
        List<String> fixed = new ArrayList<>(List.of("2.0"));
        Set<String> functions = new HashSet<>(Set.of("load"));
        Advisory advisory =
                new Advisory(
                        "GHSA-x",
                        aliases,
                        Ecosystem.PYPI,
                        "pyyaml",
                        ranges,
                        fixed,
                        functions,
                        OptionalDouble.of(9.8),
                        Optional.empty(),
                        "bad load",
                        NOW);
        aliases.clear();
        ranges.clear();
        fixed.clear();
        functions.clear();
        assertEquals(Set.of("CVE-2026-1"), advisory.aliases());
        assertEquals(List.of("<2.0"), advisory.affectedRanges());
        assertEquals(List.of("2.0"), advisory.fixedVersions());
        assertEquals(Set.of("load"), advisory.vulnerableFunctions());
        assertThrows(UnsupportedOperationException.class, () -> advisory.aliases().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> advisory.affectedRanges().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> advisory.fixedVersions().add("x"));
        assertThrows(
                UnsupportedOperationException.class, () -> advisory.vulnerableFunctions().add("x"));
    }

    @Test
    void nfr6_findingDecisionAndAuditListsAreCopiedAndReadOnly() {
        List<Evidence> evidence = new ArrayList<>(List.of(new Evidence("app.py", 3)));
        Finding finding =
                new Finding(
                        "f1",
                        "me/demo",
                        "GHSA-x",
                        new Dependency(Ecosystem.PYPI, "pyyaml", "5.3", true, Optional.empty()),
                        Reachability.REACHABLE,
                        Severity.CRITICAL,
                        OptionalDouble.of(9.8),
                        Optional.of("5.4"),
                        evidence);
        List<Command> commands = new ArrayList<>(List.of(new WriteLog("f1")));
        List<Integer> lines = new ArrayList<>(List.of(5));
        Decision decision = new Decision("f1", commands, lines, "hash");
        AuditRecord audit =
                new AuditRecord(
                        NOW,
                        "e1",
                        "me/demo",
                        "f1",
                        "{}",
                        "hash",
                        lines,
                        Optional.empty(),
                        ActionType.WRITE_LOG,
                        Outcome.SUCCEEDED,
                        "logged");
        evidence.clear();
        commands.clear();
        lines.clear();
        assertEquals(1, finding.evidence().size());
        assertEquals(1, decision.commands().size());
        assertEquals(List.of(5), decision.ruleLines());
        assertEquals(List.of(5), audit.ruleLines());
        assertThrows(UnsupportedOperationException.class, () -> finding.evidence().clear());
        assertThrows(UnsupportedOperationException.class, () -> decision.commands().clear());
        assertThrows(UnsupportedOperationException.class, () -> decision.ruleLines().clear());
        assertThrows(UnsupportedOperationException.class, () -> audit.ruleLines().clear());
    }
}
