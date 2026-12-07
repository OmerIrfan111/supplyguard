package io.supplyguard.core;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The permanent account of one decision and action (FR-20). Immutable.
 *
 * @param time when the action ended
 * @param eventId event that caused it
 * @param repo repository as owner/name
 * @param findingId finding concerned
 * @param inputJson the facts the decision was based on, without secrets
 * @param policyHash policy used
 * @param ruleLines policy lines that matched
 * @param llmProposal what the model suggested, if it was asked
 * @param action kind of action
 * @param outcome how it ended
 * @param detail explanation for people
 */
public record AuditRecord(
        Instant time,
        String eventId,
        String repo,
        String findingId,
        String inputJson,
        String policyHash,
        List<Integer> ruleLines,
        Optional<String> llmProposal,
        ActionType action,
        Outcome outcome,
        String detail) {
    /**
     * Validates and copies.
     *
     * @param time when the action ended
     * @param eventId event that caused it
     * @param repo repository
     * @param findingId finding concerned
     * @param inputJson facts used
     * @param policyHash policy used
     * @param ruleLines matching lines
     * @param llmProposal model suggestion
     * @param action kind of action
     * @param outcome how it ended
     * @param detail explanation
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if an identifier is blank or repo is not owner/name
     * @requires inputJson and detail contain no secrets
     * @ensures later changes to ruleLines do not affect this record
     */
    public AuditRecord {
        Objects.requireNonNull(time, "time");
        Checks.text(eventId, "eventId");
        Checks.repository(repo);
        Checks.text(findingId, "findingId");
        Objects.requireNonNull(inputJson, "inputJson");
        Checks.text(policyHash, "policyHash");
        ruleLines = List.copyOf(ruleLines);
        Objects.requireNonNull(llmProposal, "llmProposal");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(detail, "detail");
    }
}
