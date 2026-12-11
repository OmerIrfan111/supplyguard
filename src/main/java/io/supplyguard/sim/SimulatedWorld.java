package io.supplyguard.sim;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Checks;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Fixed repositories, dependencies, advisories and reachability facts for offline runs (FR-21).
 * Every advisory id starts with {@code SIM-} and every summary says it is simulated, so none can be
 * mistaken for a real advisory. Immutable.
 */
public final class SimulatedWorld {
    private static final Instant PUBLISHED = Instant.parse("2026-12-01T00:00:00Z");

    private final Map<String, List<Dependency>> inventories;
    private final Map<String, Advisory> advisories;
    private final Map<String, Optional<Evidence>> reachability;

    private SimulatedWorld(
            Map<String, List<Dependency>> inventories,
            Map<String, Advisory> advisories,
            Map<String, Optional<Evidence>> reachability) {
        this.inventories = Map.copyOf(inventories);
        this.advisories = Map.copyOf(advisories);
        this.reachability = Map.copyOf(reachability);
    }

    /**
     * Builds the demonstration world: three repositories, eleven dependencies, ten advisories.
     *
     * @return the world
     * @requires true
     * @ensures the same world on every call
     */
    public static SimulatedWorld demo() {
        Map<String, List<Dependency>> inv = new LinkedHashMap<>();
        inv.put(
                "sim/shop-web",
                List.of(
                        npm("lodash", "4.17.20"),
                        npm("express", "4.17.1"),
                        npmVia("minimist", "1.2.5", "mkdirp"),
                        npm("axios", "0.21.0")));
        inv.put(
                "sim/data-api",
                List.of(
                        pypi("pyyaml", "5.3"),
                        pypi("requests", "2.25.0"),
                        pypi("jinja2", "2.11.2"),
                        new Dependency(
                                Ecosystem.PYPI,
                                "urllib3",
                                "1.26.4",
                                false,
                                Optional.of("requests"))));
        inv.put(
                "sim/ops-cli",
                List.of(
                        npm("minimist", "1.2.0"),
                        npm("chalk", "4.1.0"),
                        npm("node-fetch", "2.6.0")));
        Map<String, Advisory> adv = new LinkedHashMap<>();
        add(adv, "SIM-0001", Ecosystem.NPM, "lodash", "<4.17.21", "4.17.21", 7.2, null);
        add(adv, "SIM-0002", Ecosystem.NPM, "minimist", "<1.2.6", "1.2.6", 9.8, null);
        add(adv, "SIM-0003", Ecosystem.NPM, "axios", "<0.21.1", "0.21.1", 5.9, null);
        add(adv, "SIM-0004", Ecosystem.NPM, "node-fetch", "<2.6.7", "2.6.7", 8.8, null);
        add(adv, "SIM-0005", Ecosystem.PYPI, "pyyaml", "<5.4", "5.4", 9.8, null);
        add(adv, "SIM-0006", Ecosystem.PYPI, "jinja2", "<2.11.3", "2.11.3", 5.3, null);
        add(adv, "SIM-0007", Ecosystem.PYPI, "urllib3", "<1.26.5", "1.26.5", 7.5, null);
        add(adv, "SIM-0008", Ecosystem.NPM, "express", "<4.17.0", "4.17.0", 6.1, null);
        add(adv, "SIM-0009", Ecosystem.PYPI, "requests", "<2.20.0", "2.20.0", 6.1, null);
        add(adv, "SIM-0010", Ecosystem.NPM, "chalk", "<4.1.1", "4.1.1", -1, Severity.LOW);
        Map<String, Optional<Evidence>> reach = new LinkedHashMap<>();
        reach.put(key("sim/shop-web", "SIM-0001"), Optional.of(new Evidence("src/cart.js", 42)));
        reach.put(key("sim/shop-web", "SIM-0002"), Optional.empty());
        reach.put(key("sim/data-api", "SIM-0005"), Optional.of(new Evidence("app/config.py", 17)));
        reach.put(key("sim/data-api", "SIM-0007"), Optional.empty());
        reach.put(key("sim/ops-cli", "SIM-0002"), Optional.of(new Evidence("bin/cli.js", 5)));
        return new SimulatedWorld(inv, adv, reach);
    }

    private static Dependency npm(String name, String version) {
        return new Dependency(Ecosystem.NPM, name, version, true, Optional.empty());
    }

    private static Dependency npmVia(String name, String version, String parent) {
        return new Dependency(Ecosystem.NPM, name, version, false, Optional.of(parent));
    }

    private static Dependency pypi(String name, String version) {
        return new Dependency(Ecosystem.PYPI, name, version, true, Optional.empty());
    }

    private static void add(
            Map<String, Advisory> into,
            String id,
            Ecosystem eco,
            String pkg,
            String range,
            String fixed,
            double cvss,
            Severity label) {
        into.put(
                id,
                new Advisory(
                        id,
                        Set.of(),
                        eco,
                        pkg,
                        List.of(range),
                        List.of(fixed),
                        Set.of(),
                        cvss < 0 ? OptionalDouble.empty() : OptionalDouble.of(cvss),
                        Optional.ofNullable(label),
                        "Simulated advisory for offline runs; not a real vulnerability.",
                        PUBLISHED));
    }

    private static String key(String repo, String advisoryId) {
        return repo + "|" + advisoryId;
    }

    /**
     * Lists the repositories.
     *
     * @return repository names as owner/name, in a fixed order
     * @requires true
     * @ensures nothing is mutated
     */
    public List<String> repos() {
        return List.of("sim/shop-web", "sim/data-api", "sim/ops-cli");
    }

    /**
     * Gives a repository's dependencies.
     *
     * @param repo a repository of {@link #repos}
     * @return its dependencies
     * @throws IllegalArgumentException if repo is not simulated
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Dependency> inventory(String repo) {
        List<Dependency> deps = inventories.get(Checks.text(repo, "repo"));
        if (deps == null) {
            throw new IllegalArgumentException("Not a simulated repository: " + repo);
        }
        return deps;
    }

    /**
     * Lists the advisories.
     *
     * @return every advisory, ordered by id
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Advisory> advisories() {
        return advisories.values().stream()
                .sorted(java.util.Comparator.comparing(Advisory::id))
                .toList();
    }

    /**
     * Finds an advisory.
     *
     * @param id an advisory id
     * @return the advisory, or empty if there is none with that id
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<Advisory> advisory(String id) {
        return Optional.ofNullable(advisories.get(Objects.requireNonNull(id, "id")));
    }

    /**
     * Tells whether a repository uses the flawed code of an advisory.
     *
     * @param repo a repository
     * @param advisoryId an advisory id
     * @return REACHABLE or NOT_REACHABLE where the fixture says so, otherwise UNKNOWN
     * @requires true
     * @ensures nothing is mutated
     */
    public Reachability reachability(String repo, String advisoryId) {
        Optional<Evidence> fact = reachability.get(key(repo, advisoryId));
        if (fact == null) {
            return Reachability.UNKNOWN;
        }
        return fact.isPresent() ? Reachability.REACHABLE : Reachability.NOT_REACHABLE;
    }

    /**
     * Gives the code that uses the flawed function.
     *
     * @param repo a repository
     * @param advisoryId an advisory id
     * @return one location if reachable, otherwise empty
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Evidence> evidence(String repo, String advisoryId) {
        Optional<Evidence> fact = reachability.get(key(repo, advisoryId));
        return fact == null ? List.of() : fact.stream().toList();
    }
}
