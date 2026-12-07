package io.supplyguard.core;

/**
 * Only record the finding.
 *
 * @param findingId the finding acted on
 */
public record WriteLog(String findingId) implements Command {
    /**
     * Validates.
     *
     * @param findingId the finding acted on
     * @throws NullPointerException if findingId is null
     * @throws IllegalArgumentException if findingId is blank
     * @requires true
     * @ensures findingId() is not blank
     */
    public WriteLog {
        Checks.text(findingId, "findingId");
    }

    /**
     * Tells which kind of action this is.
     *
     * @return {@link ActionType#WRITE_LOG}
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public ActionType type() {
        return ActionType.WRITE_LOG;
    }
}
