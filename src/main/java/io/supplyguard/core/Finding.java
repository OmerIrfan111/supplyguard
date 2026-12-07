package io.supplyguard.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * One vulnerable dependency in one repository. Immutable.
 *
 * @param id unique identifier
 * @param repo repository as owner/name
 * @param advisoryId the advisory that applies
 * @param dependency the vulnerable dependency
 * @param reachability whether the flaw is used
 * @param severity assigned severity (FR-9)
 * @param cvss base score, if known
 * @param fixedVersion a version that fixes it, if known
 * @param evidence places that use the flawed code
 */
public record Finding(
        String id,
        String repo,
        String advisoryId,
        Dependency dependency,
        Reachability reachability,
        Severity severity,
        OptionalDouble cvss,
        Optional<String> fixedVersion,
        List<Evidence> evidence) {
    /**
     * Validates and copies.
     *
     * @param id unique identifier
     * @param repo repository as owner/name
     * @param advisoryId the advisory that applies
     * @param dependency the vulnerable dependency
     * @param reachability whether the flaw is used
     * @param severity assigned severity
     * @param cvss base score
     * @param fixedVersion fixing version
     * @param evidence places that use the flawed code
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if a text is blank, repo is not owner/name, or reachability
     *     is REACHABLE without evidence
     * @requires true
     * @ensures a REACHABLE finding cites at least one line
     */
    public Finding {
        Checks.text(id, "id");
        Checks.repository(repo);
        Checks.text(advisoryId, "advisoryId");
        Objects.requireNonNull(dependency, "dependency");
        Objects.requireNonNull(reachability, "reachability");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(cvss, "cvss");
        Objects.requireNonNull(fixedVersion, "fixedVersion");
        evidence = List.copyOf(evidence);
        if (reachability == Reachability.REACHABLE && evidence.isEmpty()) {
            throw new IllegalArgumentException("A reachable finding needs evidence");
        }
    }
}
