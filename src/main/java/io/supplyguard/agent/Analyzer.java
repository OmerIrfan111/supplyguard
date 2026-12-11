package io.supplyguard.agent;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Finding;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.llm.Assessment;
import java.util.List;
import java.util.Map;

/**
 * Works out what an event means for its repository: the dependencies in use and the findings. Phase
 * 5 uses a simulated analyzer; phase 6 reads real manifests and advisories.
 */
@FunctionalInterface
public interface Analyzer {
    /**
     * The result of analysing one event.
     *
     * @param inventory the repository's dependencies after the event
     * @param findings the findings the event revealed, each for a dependency in inventory
     * @param assessments the model's opinions by finding id, for findings it was asked about
     */
    record Analysis(
            List<Dependency> inventory,
            List<Finding> findings,
            Map<String, Assessment> assessments) {
        /**
         * Copies the collections.
         *
         * @param inventory the dependencies
         * @param findings the findings
         * @param assessments model opinions by finding id
         * @throws NullPointerException if a collection or element is null
         * @requires true
         * @ensures all collections are unmodifiable copies
         */
        public Analysis {
            inventory = List.copyOf(inventory);
            findings = List.copyOf(findings);
            assessments = Map.copyOf(assessments);
        }

        /**
         * Creates an analysis in which no model was asked.
         *
         * @param inventory the dependencies
         * @param findings the findings
         * @throws NullPointerException if a list or element is null
         * @requires true
         * @ensures assessments() is empty
         */
        public Analysis(List<Dependency> inventory, List<Finding> findings) {
            this(inventory, findings, Map.of());
        }
    }

    /**
     * Analyses one event.
     *
     * @param record the event
     * @return the inventory and findings
     * @throws RuntimeException if analysis failed; the event is retried
     * @requires true
     * @ensures every finding is for record.repo() and a dependency of the inventory
     */
    Analysis analyse(TelemetryRecord record);
}
