package io.supplyguard.core;

import java.util.HashSet;
import java.util.List;

/**
 * What the policy chose for one finding. Immutable.
 *
 * @param findingId the finding decided
 * @param commands actions to perform, in order
 * @param ruleLines policy lines that matched; empty when the default applied
 * @param policyHash identifies the policy used
 */
public record Decision(
        String findingId, List<Command> commands, List<Integer> ruleLines, String policyHash) {
    /**
     * Validates and copies.
     *
     * @param findingId the finding decided
     * @param commands actions to perform
     * @param ruleLines matching policy lines
     * @param policyHash identifies the policy used
     * @throws NullPointerException if an argument or element is null
     * @throws IllegalArgumentException if a text is blank, commands is empty, repeats an action or
     *     names another finding, or a rule line is below 1
     * @requires true
     * @ensures commands() is non-empty and free of repeats (DSL-3)
     */
    public Decision {
        Checks.text(findingId, "findingId");
        commands = List.copyOf(commands);
        ruleLines = List.copyOf(ruleLines);
        Checks.text(policyHash, "policyHash");
        if (commands.isEmpty()) {
            throw new IllegalArgumentException("A decision has at least one command");
        }
        var keys = new HashSet<String>();
        for (Command command : commands) {
            if (!command.findingId().equals(findingId) || !keys.add(command.actionKey())) {
                throw new IllegalArgumentException(
                        "Commands must be distinct and for " + findingId);
            }
        }
        if (ruleLines.stream().anyMatch(line -> line < 1)) {
            throw new IllegalArgumentException("Rule lines start at 1");
        }
    }
}
