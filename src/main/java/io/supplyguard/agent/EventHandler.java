package io.supplyguard.agent;

import io.supplyguard.core.TelemetryRecord;

/** Does the work for one event. Called by a {@link RepoAgentWorker}. */
@FunctionalInterface
public interface EventHandler {
    /**
     * Processes one event.
     *
     * @param record the event
     * @throws RuntimeException if processing failed; the event is retried later
     * @requires no other thread is handling an event of the same repository
     * @ensures the event's effects are recorded, or an exception is thrown
     */
    void handle(TelemetryRecord record);
}
