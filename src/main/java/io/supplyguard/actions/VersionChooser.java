package io.supplyguard.actions;

import io.supplyguard.adt.Version;
import io.supplyguard.adt.VersionRange;
import io.supplyguard.core.Ecosystem;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Chooses the versions a fix may upgrade to (FR-14): published fixed versions above the current one
 * that fall in none of the affected ranges, lowest first, so the upgrade is as small as possible.
 * Unreadable versions and ranges are ignored; an unreadable range can only remove candidates, never
 * add them. Stateless, therefore thread-safe.
 */
public final class VersionChooser {
    private VersionChooser() {}

    /**
     * Lists candidate versions.
     *
     * @param ecosystem version syntax
     * @param current the version in use
     * @param affectedRanges every vulnerable range known for the package
     * @param fixedVersions published fixed versions, in any order
     * @param max most candidates wanted
     * @return at most max safe versions above current, lowest first
     * @throws IllegalArgumentException if current cannot be read or max is below 1
     * @requires no argument is null
     * @ensures no result lies in any readable affected range
     */
    public static List<String> candidates(
            Ecosystem ecosystem,
            String current,
            List<String> affectedRanges,
            List<String> fixedVersions,
            int max) {
        if (max < 1) {
            throw new IllegalArgumentException("max must be at least 1");
        }
        Version now = Version.parse(ecosystem, current);
        List<VersionRange> ranges = new ArrayList<>();
        boolean unreadable = false;
        for (String r : affectedRanges) {
            try {
                ranges.add(VersionRange.parse(ecosystem, r));
            } catch (IllegalArgumentException e) {
                unreadable = true;
            }
        }
        if (unreadable && ranges.isEmpty()) {
            return List.of();
        }
        TreeSet<Version> sorted = new TreeSet<>();
        for (String f : fixedVersions) {
            try {
                Version v = Version.parse(ecosystem, f);
                if (v.compareTo(now) > 0 && ranges.stream().noneMatch(r -> r.contains(v))) {
                    sorted.add(v);
                }
            } catch (IllegalArgumentException e) {
                // an unreadable fixed version is not a candidate
            }
        }
        return sorted.stream().limit(max).map(Version::toString).toList();
    }
}
