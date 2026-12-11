package io.supplyguard.adt;

import io.supplyguard.core.Checks;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Finding;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * An unchanging copy of what the agent knew about one repository at one moment. Immutable.
 *
 * @param name repository as owner/name
 * @param inventory its dependencies
 * @param openFindings its unresolved findings
 * @param lastAnalysedSha the last commit analysed, if any
 */
public record RepoSnapshot(
        String name,
        List<Dependency> inventory,
        List<Finding> openFindings,
        Optional<String> lastAnalysedSha) {
    /**
     * Validates and copies.
     *
     * @param name repository as owner/name
     * @param inventory its dependencies
     * @param openFindings its unresolved findings
     * @param lastAnalysedSha the last commit analysed
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if name is not owner/name
     * @requires true
     * @ensures later changes to the lists do not affect this record
     */
    public RepoSnapshot {
        Checks.repository(name);
        inventory = List.copyOf(inventory);
        openFindings = List.copyOf(openFindings);
        Objects.requireNonNull(lastAnalysedSha, "lastAnalysedSha");
    }
}
