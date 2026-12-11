package io.supplyguard.analyzer;

import io.supplyguard.adt.Version;
import io.supplyguard.adt.VersionRange;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.decider.SeverityCalculator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Matches dependencies against advisories (FR-6). Stateless, therefore thread-safe.
 *
 * <p>Known limitation: a dependency whose version cannot be parsed, or an advisory range that
 * cannot be parsed, produces no finding for that pair instead of an error, so one odd entry does
 * not stop a whole scan. Such entries are therefore not reported.
 */
public final class AdvisoryMatcher {
    private AdvisoryMatcher() {}

    /**
     * Finds the advisories that affect the dependencies.
     *
     * @param repo repository as owner/name
     * @param dependencies the dependencies in use
     * @param advisories the advisories to check
     * @return one finding per affected dependency and advisory, with reachability UNKNOWN and the
     *     severity from the advisory score alone
     * @throws NullPointerException if an argument or element is null
     * @requires repo is owner/name
     * @ensures no argument is modified; every finding's version lies in a range of its advisory
     */
    public static List<Finding> match(
            String repo, Collection<Dependency> dependencies, Collection<Advisory> advisories) {
        List<Finding> findings = new ArrayList<>();
        for (Dependency dep : dependencies) {
            Optional<Version> version = parse(dep.ecosystem(), dep.version());
            if (version.isEmpty()) {
                continue;
            }
            for (Advisory adv : advisories) {
                if (adv.ecosystem() == dep.ecosystem()
                        && sameName(dep.ecosystem(), dep.name(), adv.packageName())
                        && affected(adv, version.get())) {
                    findings.add(finding(repo, dep, version.get(), adv));
                }
            }
        }
        return List.copyOf(findings);
    }

    private static boolean sameName(Ecosystem eco, String a, String b) {
        return eco == Ecosystem.PYPI
                ? RequirementsParser.normalise(a).equals(RequirementsParser.normalise(b))
                : a.equals(b);
    }

    private static Optional<Version> parse(Ecosystem eco, String text) {
        try {
            return Optional.of(Version.parse(eco, text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static boolean affected(Advisory adv, Version version) {
        for (String text : adv.affectedRanges()) {
            try {
                if (VersionRange.parse(adv.ecosystem(), text).contains(version)) {
                    return true;
                }
            } catch (IllegalArgumentException e) {
                continue;
            }
        }
        return false;
    }

    private static Finding finding(String repo, Dependency dep, Version version, Advisory adv) {
        Optional<String> fixed =
                adv.fixedVersions().stream()
                        .map(text -> parse(adv.ecosystem(), text))
                        .flatMap(Optional::stream)
                        .filter(v -> v.compareTo(version) > 0)
                        .min(Comparator.naturalOrder())
                        .map(Version::toString);
        SeverityCalculator.Result severity =
                SeverityCalculator.assess(
                        adv.cvss(), OptionalDouble.empty(), adv.label(), Reachability.UNKNOWN);
        return new Finding(
                repo + "|" + adv.id() + "|" + dep.name() + "@" + dep.version(),
                repo,
                adv.id(),
                dep,
                Reachability.UNKNOWN,
                severity.severity(),
                adv.cvss(),
                fixed,
                List.of());
    }
}
