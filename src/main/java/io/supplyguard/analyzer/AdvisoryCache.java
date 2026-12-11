package io.supplyguard.analyzer;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Ecosystem;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers the advisories behind recent findings, so the fix flow can read every published fixed
 * version and affected range. Bounded: when full it is cleared, and the next analysis refills it.
 *
 * <p>Thread safety: a concurrent map; each advisory is immutable.
 */
public final class AdvisoryCache {
    /** Most advisories kept. */
    static final int LIMIT = 10_000;

    private final Map<String, Advisory> byKey = new ConcurrentHashMap<>();

    /**
     * Creates an empty cache.
     *
     * @requires true
     * @ensures the cache is empty
     */
    public AdvisoryCache() {
        // empty
    }

    /**
     * Stores advisories, replacing older copies.
     *
     * @param advisories advisories to keep
     * @throws NullPointerException if the collection or an element is null
     * @requires true
     * @ensures each advisory can be found by id, ecosystem and package
     */
    public void putAll(Collection<Advisory> advisories) {
        for (Advisory a : advisories) {
            if (byKey.size() >= LIMIT) {
                byKey.clear();
            }
            byKey.put(key(a.id(), a.ecosystem(), a.packageName()), a);
        }
    }

    /**
     * Finds an advisory.
     *
     * @param id advisory id
     * @param ecosystem ecosystem of the package
     * @param packageName package name, any case
     * @return the stored advisory, if any
     * @requires no argument is null
     * @ensures nothing is mutated
     */
    public Optional<Advisory> find(String id, Ecosystem ecosystem, String packageName) {
        return Optional.ofNullable(byKey.get(key(id, ecosystem, packageName)));
    }

    private static String key(String id, Ecosystem eco, String pkg) {
        Objects.requireNonNull(eco, "ecosystem");
        String name =
                eco == Ecosystem.PYPI
                        ? RequirementsParser.normalise(pkg)
                        : pkg.toLowerCase(java.util.Locale.ROOT);
        return id + "|" + eco + "|" + name;
    }
}
