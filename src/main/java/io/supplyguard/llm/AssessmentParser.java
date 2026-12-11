package io.supplyguard.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Turns a model's reply into an {@link Assessment}, refusing anything outside the schema (NFR-3).
 *
 * <p>The schema is a JSON object with exactly these keys: {@code reachability} ("reachable" or
 * "unknown"), optional {@code evidence} ({@code {"file": string, "line": integer >= 1}}), {@code
 * proposed_actions} (an array of at most four of open_fix_pr, open_ticket, send_alert, write_log)
 * and {@code explanation} (a string). One surrounding Markdown code fence is tolerated. The model
 * output is untrusted: a reply that does not fit is rejected, never repaired.
 */
public final class AssessmentParser {
    /** Longest reply accepted, in characters. */
    public static final int MAX_CHARS = 20_000;

    private static final int MAX_ACTIONS = 4;
    private static final Set<String> KEYS =
            Set.of("reachability", "evidence", "proposed_actions", "explanation");
    private static final ObjectMapper JSON =
            new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private AssessmentParser() {}

    /**
     * Parses a reply.
     *
     * @param reply the model's text
     * @return the assessment it states
     * @throws LlmFormatException if the reply is too long, not JSON, or breaks the schema
     * @requires reply is not null
     * @ensures the result's reachability is never NOT_REACHABLE
     */
    public static Assessment parse(String reply) {
        if (reply.length() > MAX_CHARS) {
            throw new LlmFormatException("The model reply is too long");
        }
        JsonNode root;
        try {
            root = JSON.readTree(unfence(reply));
        } catch (JsonProcessingException e) {
            throw new LlmFormatException("The model reply is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            throw new LlmFormatException("The model reply is not a JSON object");
        }
        for (Iterator<String> it = root.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            if (!KEYS.contains(key)) {
                throw new LlmFormatException("The model reply has an unexpected key");
            }
        }
        Reachability reachability = reachability(root.get("reachability"));
        Optional<Evidence> evidence = evidence(root.get("evidence"));
        Set<ActionType> actions = actions(root.get("proposed_actions"));
        JsonNode explanation = root.get("explanation");
        if (explanation == null || !explanation.isTextual()) {
            throw new LlmFormatException("explanation must be a string");
        }
        if (reachability == Reachability.REACHABLE && evidence.isEmpty()) {
            throw new LlmFormatException("A reachable claim must cite a line");
        }
        return new Assessment(reachability, evidence, actions, explanation.asText());
    }

    private static String unfence(String reply) {
        String s = reply.strip();
        if (s.startsWith("```") && s.endsWith("```") && s.length() >= 6) {
            int firstLine = s.indexOf('\n');
            if (firstLine > 0) {
                return s.substring(firstLine + 1, s.length() - 3);
            }
        }
        return s;
    }

    private static Reachability reachability(JsonNode node) {
        if (node == null || !node.isTextual()) {
            throw new LlmFormatException("reachability must be a string");
        }
        return switch (node.asText()) {
            case "reachable" -> Reachability.REACHABLE;
            case "unknown" -> Reachability.UNKNOWN;
            default -> throw new LlmFormatException("reachability must be reachable or unknown");
        };
    }

    private static Optional<Evidence> evidence(JsonNode node) {
        if (node == null || node.isNull()) {
            return Optional.empty();
        }
        JsonNode file = node.get("file");
        JsonNode line = node.get("line");
        if (!node.isObject()
                || node.size() != 2
                || file == null
                || !file.isTextual()
                || file.asText().isBlank()
                || line == null
                || !line.isInt()
                || line.asInt() < 1) {
            throw new LlmFormatException("evidence must be {file, line} with line at least 1");
        }
        return Optional.of(new Evidence(file.asText(), line.asInt()));
    }

    private static Set<ActionType> actions(JsonNode node) {
        if (node == null || !node.isArray() || node.size() > MAX_ACTIONS) {
            throw new LlmFormatException("proposed_actions must be an array of at most four");
        }
        Set<ActionType> out = EnumSet.noneOf(ActionType.class);
        for (JsonNode a : node) {
            if (!a.isTextual()) {
                throw new LlmFormatException("proposed_actions must hold strings");
            }
            String name = a.asText();
            if (!name.equals(name.toLowerCase(Locale.ROOT))) {
                throw new LlmFormatException("Action names are lower case");
            }
            try {
                out.add(ActionType.valueOf(name.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new LlmFormatException("Unknown action name");
            }
        }
        return out;
    }
}
