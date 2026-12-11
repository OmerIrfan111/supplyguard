package io.supplyguard.sim;

import io.supplyguard.agent.Analyzer;
import io.supplyguard.analyzer.AdvisoryMatcher;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.decider.SeverityCalculator;
import java.util.List;
import java.util.Objects;

/**
 * Analyses simulated events with the real matcher and severity rules, taking dependencies and
 * reachability from the {@link SimulatedWorld} instead of from GitHub and an LLM. A push or pull
 * request checks the whole inventory against every advisory; an advisory record checks only that
 * advisory. Immutable.
 */
public final class SimulatedAnalyzer implements Analyzer {
    private final SimulatedWorld world;

    /**
     * Creates the analyzer.
     *
     * @param world the fixture data
     * @throws NullPointerException if world is null
     * @requires true
     * @ensures nothing is analysed yet
     */
    public SimulatedAnalyzer(SimulatedWorld world) {
        this.world = Objects.requireNonNull(world, "world");
    }

    /**
     * Analyses one simulated event.
     *
     * @param record a record from {@link TelemetrySimulator}
     * @return the repository's inventory and the matching findings, with fixture reachability
     * @throws IllegalArgumentException if the repository or advisory is not simulated
     * @requires true
     * @ensures the same record always gives the same analysis
     */
    @Override
    public Analysis analyse(TelemetryRecord record) {
        String repo = record.repo();
        List<Dependency> inventory = world.inventory(repo);
        List<Advisory> candidates;
        if (record.type() == EventType.ADVISORY) {
            String id = record.attributes().get("advisory");
            candidates =
                    List.of(
                            world.advisory(id == null ? "" : id)
                                    .orElseThrow(
                                            () ->
                                                    new IllegalArgumentException(
                                                            "Unknown advisory: " + id)));
        } else {
            candidates = world.advisories();
        }
        List<Finding> findings =
                AdvisoryMatcher.match(repo, inventory, candidates).stream()
                        .map(f -> withFacts(f, candidates))
                        .toList();
        return new Analysis(inventory, findings);
    }

    private Finding withFacts(Finding f, List<Advisory> candidates) {
        Advisory adv =
                candidates.stream()
                        .filter(a -> a.id().equals(f.advisoryId()))
                        .findFirst()
                        .orElseThrow();
        Reachability reach = world.reachability(f.repo(), f.advisoryId());
        var severity =
                SeverityCalculator.assess(
                                adv.cvss(), java.util.OptionalDouble.empty(), adv.label(), reach)
                        .severity();
        return new Finding(
                f.id(),
                f.repo(),
                f.advisoryId(),
                f.dependency(),
                reach,
                severity,
                f.cvss(),
                f.fixedVersion(),
                world.evidence(f.repo(), f.advisoryId()));
    }
}
