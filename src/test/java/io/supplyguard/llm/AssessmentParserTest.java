package io.supplyguard.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * T6.4, FR-9, NFR-3. Partitions. reachability: reachable, unknown, not_reachable, other; evidence:
 * present, absent, malformed; actions: valid, unknown name, too many; shape: valid object, not
 * JSON, not an object, unknown key, duplicate key, fenced, too long.
 */
@Tag("blackbox")
class AssessmentParserTest {
    @Test
    void t64_validReachableAnswerIsParsed() {
        Assessment a =
                AssessmentParser.parse(
                        "{\"reachability\":\"reachable\",\"evidence\":{\"file\":\"app/main.py\",\"line\":4},"
                                + "\"proposed_actions\":[\"open_fix_pr\",\"open_ticket\"],\"explanation\":\"calls load\"}");
        assertEquals(Reachability.REACHABLE, a.reachability());
        assertEquals(Optional.of(new Evidence("app/main.py", 4)), a.evidence());
        assertEquals(Set.of(ActionType.OPEN_FIX_PR, ActionType.OPEN_TICKET), a.proposedActions());
        assertEquals("calls load", a.explanation());
    }

    @Test
    void t64_unknownWithoutEvidenceAndFencedJsonAreAccepted() {
        Assessment a =
                AssessmentParser.parse(
                        "```json\n{\"reachability\":\"unknown\",\"proposed_actions\":[],\"explanation\":\"\"}\n```");
        assertEquals(Reachability.UNKNOWN, a.reachability());
        assertTrue(a.evidence().isEmpty());
    }

    @Test
    void t64_modelCannotDeclareNotReachable() {
        assertThrows(
                LlmFormatException.class,
                () ->
                        AssessmentParser.parse(
                                "{\"reachability\":\"not_reachable\",\"proposed_actions\":[],\"explanation\":\"x\"}"));
    }

    @Test
    void t64_reachableWithoutEvidenceIsRejected() {
        assertThrows(
                LlmFormatException.class,
                () ->
                        AssessmentParser.parse(
                                "{\"reachability\":\"reachable\",\"proposed_actions\":[],\"explanation\":\"x\"}"));
    }

    @Test
    void t64_malformedAnswersAreRejected() {
        String[] bad = {
            "not json at all",
            "[1,2]",
            "{\"reachability\":\"unknown\",\"proposed_actions\":[],\"explanation\":\"x\",\"extra\":1}",
            "{\"reachability\":\"unknown\",\"reachability\":\"reachable\",\"proposed_actions\":[],\"explanation\":\"x\"}",
            "{\"reachability\":\"unknown\",\"proposed_actions\":[\"merge_pr\"],\"explanation\":\"x\"}",
            "{\"reachability\":\"unknown\",\"proposed_actions\":\"open_ticket\",\"explanation\":\"x\"}",
            "{\"reachability\":\"reachable\",\"evidence\":{\"file\":\"a.py\",\"line\":0},\"proposed_actions\":[],\"explanation\":\"x\"}",
            "{\"reachability\":\"reachable\",\"evidence\":{\"file\":\"a.py\",\"line\":\"4\"},\"proposed_actions\":[],\"explanation\":\"x\"}",
            "{\"reachability\":\"maybe\",\"proposed_actions\":[],\"explanation\":\"x\"}",
            "{\"reachability\":\"unknown\",\"proposed_actions\":[]}",
            "",
        };
        for (String s : bad) {
            assertThrows(LlmFormatException.class, () -> AssessmentParser.parse(s), s);
        }
    }

    @Test
    void t64_oversizedAnswerIsRejected() {
        String huge =
                "{\"reachability\":\"unknown\",\"proposed_actions\":[],\"explanation\":\""
                        + "a".repeat(AssessmentParser.MAX_CHARS)
                        + "\"}";
        assertThrows(LlmFormatException.class, () -> AssessmentParser.parse(huge));
    }
}
