package io.supplyguard.agent;

import io.supplyguard.core.ActionResult;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Finding;

/**
 * Carries out one command in the outside world. Phase 5 has a console adapter and a recording mock;
 * phase 6 adds GitHub and Slack.
 */
public interface ActionAdapter {
    /**
     * Performs a command.
     *
     * @param command what to do
     * @param finding the finding it is about, for wording the message
     * @return what happened, with a link if one was created
     * @throws RuntimeException if the action failed and may be retried
     * @requires command.findingId().equals(finding.id()); safe to call again for the same command
     *     after a failure
     * @ensures the result's command is command
     */
    ActionResult perform(Command command, Finding finding);

    /**
     * Performs a command, knowing the decision that chose it, so messages can name the rule.
     *
     * @param command what to do
     * @param finding the finding it is about
     * @param decision the decision that contains command
     * @return what happened, with a link if one was created
     * @throws RuntimeException if the action failed and may be retried
     * @requires command is one of decision.commands(); safe to call again after a failure
     * @ensures the result's command is command
     */
    default ActionResult perform(Command command, Finding finding, Decision decision) {
        return perform(command, finding);
    }
}
