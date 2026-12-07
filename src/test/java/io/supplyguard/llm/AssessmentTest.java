package io.supplyguard.llm;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Partitions. reachability: reachable with and without evidence, unknown, not reachable. */
@Tag("blackbox")
class AssessmentTest {

    @Test
    void fr12_modelCanNeverDeclareAFindingNotReachable() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new Assessment(
                                Reachability.NOT_REACHABLE, Optional.empty(), Set.of(), ""));
    }

    @Test
    void fr8_reachableNeedsACitedLine() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new Assessment(Reachability.REACHABLE, Optional.empty(), Set.of(), ""));
        assertDoesNotThrow(
                () ->
                        new Assessment(
                                Reachability.REACHABLE,
                                Optional.of(new Evidence("a.py", 2)),
                                Set.of(),
                                "called"));
    }

    @Test
    void nfr8_requestAndAnswerCollectionsAreCopiedAndReadOnly() {
        Set<ActionType> actions = new HashSet<>(Set.of(ActionType.OPEN_FIX_PR));
        Assessment answer =
                new Assessment(Reachability.UNKNOWN, Optional.empty(), actions, "");
        Set<String> functions = new HashSet<>(Set.of("load"));
        Map<String, String> snippets = new HashMap<>(Map.of("a.py", "x"));
        AssessmentRequest request =
                new AssessmentRequest("f1", "pyyaml", "s", functions, snippets);
        actions.clear();
        functions.clear();
        snippets.clear();
        assertDoesNotThrow(() -> answer.proposedActions().iterator().next());
        assertDoesNotThrow(() -> request.vulnerableFunctions().iterator().next());
        assertDoesNotThrow(() -> request.snippets().get("a.py").length());
        assertThrows(
                UnsupportedOperationException.class, () -> answer.proposedActions().clear());
        assertThrows(
                UnsupportedOperationException.class, () -> request.vulnerableFunctions().clear());
        assertThrows(UnsupportedOperationException.class, () -> request.snippets().clear());
    }
}
