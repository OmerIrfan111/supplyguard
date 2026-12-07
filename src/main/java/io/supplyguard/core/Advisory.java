package io.supplyguard.core;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * A published vulnerability for one package. Immutable.
 *
 * @param id main identifier, such as a GHSA or CVE number
 * @param aliases other identifiers of the same flaw
 * @param ecosystem ecosystem of the package
 * @param packageName affected package
 * @param affectedRanges version range expressions that are vulnerable
 * @param fixedVersions versions that contain a fix
 * @param vulnerableFunctions names of the flawed functions, if published
 * @param cvss base score from 0 to 10, if published
 * @param label severity word from the source, if published
 * @param summary untrusted description text
 * @param updated when the source last changed it
 */
public record Advisory(
        String id,
        Set<String> aliases,
        Ecosystem ecosystem,
        String packageName,
        List<String> affectedRanges,
        List<String> fixedVersions,
        Set<String> vulnerableFunctions,
        OptionalDouble cvss,
        Optional<Severity> label,
        String summary,
        Instant updated) {
    private static final double MAX_SCORE = 10.0;

    /**
     * Validates and copies.
     *
     * @param id main identifier
     * @param aliases other identifiers
     * @param ecosystem ecosystem of the package
     * @param packageName affected package
     * @param affectedRanges vulnerable version ranges
     * @param fixedVersions versions with a fix
     * @param vulnerableFunctions flawed functions
     * @param cvss base score
     * @param label severity word
     * @param summary description text
     * @param updated last change
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if id or packageName is blank, affectedRanges is empty, or
     *     cvss is not a number from 0 to 10
     * @requires true
     * @ensures later changes to the collections do not affect this record
     */
    public Advisory {
        Checks.text(id, "id");
        aliases = Set.copyOf(aliases);
        Objects.requireNonNull(ecosystem, "ecosystem");
        Checks.text(packageName, "packageName");
        affectedRanges = List.copyOf(affectedRanges);
        fixedVersions = List.copyOf(fixedVersions);
        vulnerableFunctions = Set.copyOf(vulnerableFunctions);
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(summary, "summary");
        Objects.requireNonNull(updated, "updated");
        if (affectedRanges.isEmpty()) {
            throw new IllegalArgumentException("affectedRanges must not be empty");
        }
        if (cvss.isPresent()) {
            double score = cvss.getAsDouble();
            if (!(score >= 0 && score <= MAX_SCORE)) {
                throw new IllegalArgumentException("cvss must be from 0 to 10");
            }
        }
    }
}
