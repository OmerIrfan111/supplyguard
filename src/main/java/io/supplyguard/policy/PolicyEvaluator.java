package io.supplyguard.policy;

import io.supplyguard.core.Channel;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.OpenTicket;
import io.supplyguard.core.SendAlert;
import io.supplyguard.core.WriteLog;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Decides what to do about a finding by running a policy (FR-13). */
public final class PolicyEvaluator {
    private PolicyEvaluator() {}

    /**
     * Runs the rules top to bottom. The first matching rule decides, unless it ends in CONTINUE, in
     * which case later rules are tried too and their actions are added. An action already chosen is
     * not repeated. If no rule matches, the finding is only logged.
     *
     * @param policy a checked policy
     * @param finding the finding to decide about
     * @return the decision, naming the matching rule lines and the policy's hash
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures the result has at least one command, all distinct and for finding; it is exactly one
     *     WriteLog when no rule matches
     */
    public static Decision evaluate(Policy policy, Finding finding) {
        Facts facts = Facts.of(finding);
        Map<String, Command> chosen = new LinkedHashMap<>();
        List<Integer> lines = new ArrayList<>();
        for (Rule rule : policy.rules()) {
            if (!rule.condition().evaluate(facts)) {
                continue;
            }
            lines.add(rule.line());
            for (ActionSpec action : rule.actions()) {
                Command command = command(action, finding.id());
                chosen.putIfAbsent(command.actionKey(), command);
            }
            if (!rule.cont()) {
                break;
            }
        }
        if (chosen.isEmpty()) {
            Command log = new WriteLog(finding.id());
            chosen.put(log.actionKey(), log);
        }
        return new Decision(finding.id(), List.copyOf(chosen.values()), lines, policy.hash());
    }

    private static Command command(ActionSpec action, String findingId) {
        return switch (action.kind()) {
            case PR -> new OpenFixPr(findingId);
            case TICKET -> new OpenTicket(findingId);
            case ALERT ->
                    new SendAlert(
                            findingId,
                            Channel.valueOf(
                                    action.channel().orElseThrow().toUpperCase(Locale.ROOT)));
            case LOG -> new WriteLog(findingId);
        };
    }
}
