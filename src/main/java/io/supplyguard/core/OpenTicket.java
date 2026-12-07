package io.supplyguard.core;

/**
 * Open an issue that describes the finding.
 *
 * @param findingId the finding acted on
 */
public record OpenTicket(String findingId) implements Command {
    /**
     * Validates.
     *
     * @param findingId the finding acted on
     * @throws NullPointerException if findingId is null
     * @throws IllegalArgumentException if findingId is blank
     * @requires true
     * @ensures findingId() is not blank
     */
    public OpenTicket {
        Checks.text(findingId, "findingId");
    }

    /**
     * Tells which kind of action this is.
     *
     * @return {@link ActionType#OPEN_TICKET}
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public ActionType type() {
        return ActionType.OPEN_TICKET;
    }
}
