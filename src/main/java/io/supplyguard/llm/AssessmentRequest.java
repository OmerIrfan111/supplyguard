package io.supplyguard.llm;

import io.supplyguard.core.Checks;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What a model is told about a finding. Immutable.
 *
 * @param findingId finding concerned
 * @param packageName vulnerable package
 * @param advisorySummary untrusted advisory text
 * @param vulnerableFunctions flawed functions, if known
 * @param snippets untrusted source code by file path
 */
public record AssessmentRequest(
        String findingId,
        String packageName,
        String advisorySummary,
        Set<String> vulnerableFunctions,
        Map<String, String> snippets) {
    /**
     * Validates and copies.
     *
     * @param findingId finding concerned
     * @param packageName vulnerable package
     * @param advisorySummary advisory text
     * @param vulnerableFunctions flawed functions
     * @param snippets source code by path
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if findingId or packageName is blank
     * @requires snippets contain no secrets
     * @ensures later changes to the collections do not affect this record
     */
    public AssessmentRequest {
        Checks.text(findingId, "findingId");
        Checks.text(packageName, "packageName");
        Objects.requireNonNull(advisorySummary, "advisorySummary");
        vulnerableFunctions = Set.copyOf(vulnerableFunctions);
        snippets = Map.copyOf(snippets);
    }
}
