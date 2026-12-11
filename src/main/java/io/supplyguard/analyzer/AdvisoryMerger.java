package io.supplyguard.analyzer;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Severity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Joins advisories that describe the same flaw in the same package (T6.6). Two advisories are the
 * same flaw when they share an identifier, counting aliases, directly or through a chain. The
 * merged advisory keeps a GHSA identifier as its id when there is one, the union of identifiers,
 * ranges, fixes and functions, the highest score and label, the first non-blank summary and the
 * latest update. Stateless, therefore thread-safe.
 */
public final class AdvisoryMerger {
    private AdvisoryMerger() {}

    /**
     * Merges a list.
     *
     * @param advisories advisories from any sources
     * @return one advisory per flaw and package, in order of first appearance
     * @throws NullPointerException if the list or an element is null
     * @requires true
     * @ensures merging the result again gives the result
     */
    public static List<Advisory> merge(List<Advisory> advisories) {
        int n = advisories.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        Map<String, Integer> owner = new HashMap<>();
        for (int i = 0; i < n; i++) {
            Advisory a = advisories.get(i);
            for (String id : ids(a)) {
                String key = a.ecosystem() + "|" + a.packageName() + "|" + id;
                Integer j = owner.putIfAbsent(key, i);
                if (j != null) {
                    union(parent, i, j);
                }
            }
        }
        Map<Integer, List<Advisory>> groups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            groups.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(advisories.get(i));
        }
        return groups.values().stream().map(AdvisoryMerger::join).toList();
    }

    private static Set<String> ids(Advisory a) {
        Set<String> s = new LinkedHashSet<>();
        s.add(a.id());
        s.addAll(a.aliases());
        return s;
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent[Math.max(ra, rb)] = Math.min(ra, rb);
        }
    }

    private static Advisory join(List<Advisory> group) {
        if (group.size() == 1) {
            return group.get(0);
        }
        Advisory first = group.get(0);
        Set<String> allIds = new LinkedHashSet<>();
        Set<String> ranges = new LinkedHashSet<>();
        Set<String> fixed = new LinkedHashSet<>();
        Set<String> functions = new LinkedHashSet<>();
        OptionalDouble cvss = OptionalDouble.empty();
        Optional<Severity> label = Optional.empty();
        String summary = "";
        Instant updated = first.updated();
        for (Advisory a : group) {
            allIds.addAll(ids(a));
            ranges.addAll(a.affectedRanges());
            fixed.addAll(a.fixedVersions());
            functions.addAll(a.vulnerableFunctions());
            if (a.cvss().isPresent()
                    && (cvss.isEmpty() || a.cvss().getAsDouble() > cvss.getAsDouble())) {
                cvss = a.cvss();
            }
            if (a.label().isPresent()
                    && (label.isEmpty() || a.label().get().compareTo(label.get()) > 0)) {
                label = a.label();
            }
            if (summary.isBlank()) {
                summary = a.summary();
            }
            if (a.updated().isAfter(updated)) {
                updated = a.updated();
            }
        }
        String id =
                allIds.stream()
                        .filter(s -> s.startsWith("GHSA-"))
                        .findFirst()
                        .orElse(
                                group.stream()
                                        .map(Advisory::id)
                                        .min(Comparator.naturalOrder())
                                        .orElseThrow());
        allIds.remove(id);
        Ecosystem eco = first.ecosystem();
        return new Advisory(
                id,
                allIds,
                eco,
                first.packageName(),
                List.copyOf(ranges),
                List.copyOf(fixed),
                functions,
                cvss,
                label,
                summary,
                updated);
    }
}
