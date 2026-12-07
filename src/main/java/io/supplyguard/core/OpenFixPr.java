package io.supplyguard.core;

/**
 * Open a pull request that upgrades the vulnerable package.
 *
 * @param findingId the finding acted on
 */
public record OpenFixPr(String findingId) implements Command {
    /**
     * Validates.
     *
     * @param findingId the finding acted on
     * @throws NullPointerException if findingId is null
     * @throws IllegalArgumentException if findingId is blank
     * @requires true
     * @ensures findingId() is not blank
     */
    public OpenFixPr {
        Checks.text(findingId, "findingId");
    }

    /**
     * Tells which kind of action this is.
     *
     * @return {@link ActionType#OPEN_FIX_PR}
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public ActionType type() {
        return ActionType.OPEN_FIX_PR;
    }
}
