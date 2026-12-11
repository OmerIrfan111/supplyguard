package io.supplyguard.policy;

import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * The values a policy can test for one finding (FR-11). Immutable.
 *
 * @param severity the finding's severity
 * @param reachability whether the vulnerable code is used
 * @param cvss the score, if the advisory has one
 * @param packageName the package name
 * @param ecosystem where the package comes from
 * @param direct whether the project names the package itself
 * @param fixAvailable whether a fixed version is known
 */
public record Facts(
        Severity severity,
        Reachability reachability,
        OptionalDouble cvss,
        String packageName,
        Ecosystem ecosystem,
        boolean direct,
        boolean fixAvailable) {
    /**
     * Validates.
     *
     * @param severity the finding's severity
     * @param reachability whether the vulnerable code is used
     * @param cvss the score, if any
     * @param packageName the package name
     * @param ecosystem where the package comes from
     * @param direct whether the project names the package itself
     * @param fixAvailable whether a fixed version is known
     * @throws NullPointerException if an object argument is null
     * @requires true
     * @ensures no component is null
     */
    public Facts {
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(reachability, "reachability");
        Objects.requireNonNull(cvss, "cvss");
        Objects.requireNonNull(packageName, "packageName");
        Objects.requireNonNull(ecosystem, "ecosystem");
    }

    /**
     * Reads the facts from a finding.
     *
     * @param finding the finding
     * @return its testable values
     * @throws NullPointerException if finding is null
     * @requires true
     * @ensures fixAvailable() is true exactly when finding has a fixed version
     */
    public static Facts of(Finding finding) {
        return new Facts(
                finding.severity(),
                finding.reachability(),
                finding.cvss(),
                finding.dependency().name(),
                finding.dependency().ecosystem(),
                finding.dependency().direct(),
                finding.fixedVersion().isPresent());
    }
}
