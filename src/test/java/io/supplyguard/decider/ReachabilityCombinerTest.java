package io.supplyguard.decider;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.supplyguard.analyzer.ReachabilityAnalyzer;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import io.supplyguard.llm.Assessment;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-8, FR-9, NFR-3. Partitions. static: reachable, not reachable (imported), not reachable (never
 * imported), unknown; dependency: direct, transitive; model: none, reachable, unknown.
 */
@Tag("blackbox")
class ReachabilityCombinerTest {
    private static final Evidence E = new Evidence("a.py", 2);
    private static final ReachabilityAnalyzer.Result REACH =
            new ReachabilityAnalyzer.Result(Reachability.REACHABLE, List.of(E), "r", true);
    private static final ReachabilityAnalyzer.Result UNUSED =
            new ReachabilityAnalyzer.Result(Reachability.NOT_REACHABLE, List.of(), "u", true);
    private static final ReachabilityAnalyzer.Result ABSENT =
            new ReachabilityAnalyzer.Result(Reachability.NOT_REACHABLE, List.of(), "a", false);
    private static final ReachabilityAnalyzer.Result UNSURE =
            new ReachabilityAnalyzer.Result(Reachability.UNKNOWN, List.of(), "?", true);
    private static final Optional<Assessment> MODEL_YES =
            Optional.of(new Assessment(Reachability.REACHABLE, Optional.of(E), Set.of(), "x"));
    private static final Optional<Assessment> MODEL_UNSURE =
            Optional.of(new Assessment(Reachability.UNKNOWN, Optional.empty(), Set.of(), "x"));

    @Test
    void staticAnalysisWinsWhenItIsSure() {
        assertEquals(
                Reachability.REACHABLE, ReachabilityCombiner.combine(REACH, true, MODEL_UNSURE));
        assertEquals(
                Reachability.NOT_REACHABLE, ReachabilityCombiner.combine(UNUSED, true, MODEL_YES));
        assertEquals(
                Reachability.NOT_REACHABLE,
                ReachabilityCombiner.combine(ABSENT, true, Optional.empty()));
    }

    @Test
    void transitiveNeverImportedIsUnknown() {
        assertEquals(
                Reachability.UNKNOWN,
                ReachabilityCombiner.combine(ABSENT, false, Optional.empty()));
        assertEquals(
                Reachability.NOT_REACHABLE,
                ReachabilityCombiner.combine(UNUSED, false, Optional.empty()));
    }

    @Test
    void modelCanOnlyRaiseAnUnknown() {
        assertEquals(Reachability.REACHABLE, ReachabilityCombiner.combine(UNSURE, true, MODEL_YES));
        assertEquals(
                Reachability.UNKNOWN, ReachabilityCombiner.combine(UNSURE, true, MODEL_UNSURE));
        assertEquals(
                Reachability.UNKNOWN, ReachabilityCombiner.combine(UNSURE, true, Optional.empty()));
    }
}
