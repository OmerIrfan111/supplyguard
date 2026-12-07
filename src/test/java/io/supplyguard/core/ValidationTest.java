package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Partitions. text: null, blank, valid; repository: owner/name, other; CVSS: below 0, in range,
 * above 10, not a number, absent; line: below 1, 1 or more; dependency: direct or transitive, with
 * or without parent; reachability: with or without evidence; commands: none, distinct, repeated,
 * foreign finding; URL: https, other. Boundary values: CVSS -0.1, 0, 10, 10.1; line 0 and 1.
 */
@Tag("blackbox")
class ValidationTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final Dependency DIRECT =
            new Dependency(Ecosystem.NPM, "lodash", "4.17.20", true, Optional.empty());

    private static Advisory advisory(OptionalDouble cvss, List<String> ranges) {
        return new Advisory(
                "GHSA-x",
                Set.of(),
                Ecosystem.NPM,
                "lodash",
                ranges,
                List.of(),
                Set.of(),
                cvss,
                Optional.empty(),
                "",
                NOW);
    }

    private static Finding finding(Reachability reachability, List<Evidence> evidence) {
        return new Finding(
                "f1",
                "me/demo",
                "GHSA-x",
                DIRECT,
                reachability,
                Severity.HIGH,
                OptionalDouble.empty(),
                Optional.empty(),
                evidence);
    }

    @Test
    void nfr6_nullTextIsRejected() {
        assertThrows(NullPointerException.class, () -> new WriteLog(null));
        assertThrows(NullPointerException.class, () -> new EventLog("e", null, "m", Map.of()));
    }

    @Test
    void nfr6_blankTextIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new OpenFixPr(" "));
        assertThrows(IllegalArgumentException.class, () -> new OpenTicket(""));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Dependency(Ecosystem.NPM, "", "1", true, Optional.empty()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"demo", "a/b/c", "me/de mo", "me/demo;ls", ""})
    void nfr6_badRepositoryNamesAreRejected(String repo) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new TelemetryRecord("e", EventType.PUSH, repo, Map.of(), NOW));
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.1, 10.1, Double.NaN})
    void fr9_scoresOutsideZeroToTenAreRejected(double score) {
        assertThrows(
                IllegalArgumentException.class,
                () -> advisory(OptionalDouble.of(score), List.of("<1")));
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, 10.0})
    void fr9_boundaryScoresAreAccepted(double score) {
        assertDoesNotThrow(() -> advisory(OptionalDouble.of(score), List.of("<1")));
    }

    @Test
    void fr6_advisoryWithoutAnyAffectedRangeIsRejected() {
        assertThrows(
                IllegalArgumentException.class, () -> advisory(OptionalDouble.empty(), List.of()));
    }

    @Test
    void fr8_evidenceLinesStartAtOne() {
        assertThrows(IllegalArgumentException.class, () -> new Evidence("a.py", 0));
        assertDoesNotThrow(() -> new Evidence("a.py", 1));
    }

    @Test
    void fr5_directDependencyHasNoParentAndTransitiveOneDoes() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new Dependency(Ecosystem.NPM, "a", "1", true, Optional.of("b")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Dependency(Ecosystem.NPM, "a", "1", false, Optional.empty()));
        assertDoesNotThrow(() -> new Dependency(Ecosystem.NPM, "a", "1", false, Optional.of("b")));
    }

    @Test
    void fr8_reachableFindingMustCiteEvidence() {
        assertThrows(
                IllegalArgumentException.class, () -> finding(Reachability.REACHABLE, List.of()));
        assertDoesNotThrow(() -> finding(Reachability.UNKNOWN, List.of()));
    }

    @Test
    void dsl3_decisionNeedsDistinctCommandsForItsOwnFinding() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new Decision("f1", List.of(), List.of(), "h"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new Decision(
                                "f1",
                                List.of(new WriteLog("f1"), new WriteLog("f1")),
                                List.of(),
                                "h"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Decision("f1", List.of(new WriteLog("f2")), List.of(), "h"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Decision("f1", List.of(new WriteLog("f1")), List.of(0), "h"));
    }

    @Test
    void srs333_actionLinksMustUseHttps() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ActionResult(
                                new WriteLog("f1"),
                                Outcome.SUCCEEDED,
                                Optional.of("http://x"),
                                ""));
    }

    @Test
    void fr22_actionKeysAreStableAndDistinctPerAction() {
        assertEquals("OPEN_FIX_PR:f1", new OpenFixPr("f1").actionKey());
        assertEquals("SEND_ALERT:f1:SLACK", new SendAlert("f1", Channel.SLACK).actionKey());
        assertEquals("SEND_ALERT:f1:GITHUB", new SendAlert("f1", Channel.GITHUB).actionKey());
    }
}
