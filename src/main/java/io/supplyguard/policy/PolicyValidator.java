package io.supplyguard.policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Checks the meaning of parsed rules (DSL-3): every field exists, every literal suits its field,
 * every operator is allowed for its field, every alert channel is supported, and there is at least
 * one rule.
 */
public final class PolicyValidator {
    private static final Set<String> CHANNELS = Set.of("github", "slack");

    private PolicyValidator() {}

    /**
     * Finds every problem in a list of rules.
     *
     * @param rules parsed rules
     * @return the problems in position order, empty if the rules are valid
     * @throws NullPointerException if rules or a rule is null
     * @requires true
     * @ensures nothing is mutated; the result is unmodifiable
     */
    public static List<PolicyError> check(List<Rule> rules) {
        List<PolicyError> errors = new ArrayList<>();
        if (rules.isEmpty()) {
            errors.add(
                    new PolicyError(
                            1, 1, "The policy has no rules; add at least one IF ... THEN rule"));
        }
        for (Rule rule : rules) {
            for (Expr.Compare c : ExprOps.compares(rule.condition())) {
                problem(c).ifPresent(m -> errors.add(at(c.line(), c.column(), m)));
            }
            for (ActionSpec action : rule.actions()) {
                action.channel()
                        .flatMap(PolicyValidator::channelProblem)
                        .ifPresent(m -> errors.add(at(action.line(), action.column(), m)));
            }
        }
        return errors.stream().sorted().toList();
    }

    private static Optional<String> problem(Expr.Compare c) {
        Optional<Field> found = Field.byWord(c.field());
        if (found.isEmpty()) {
            return Optional.of(
                    "Unknown field '" + c.field() + "'; the fields are " + Field.allWords());
        }
        Field field = found.get();
        if (!field.accepts(c.value())) {
            return Optional.of(
                    "Field '"
                            + field.word()
                            + "' needs "
                            + field.expects()
                            + ", not "
                            + c.value().toText());
        }
        if (field.equalityOnly() && !c.op().isEquality()) {
            return Optional.of(
                    "Field '" + field.word() + "' allows only == and !=, not " + c.op().symbol());
        }
        return Optional.empty();
    }

    private static Optional<String> channelProblem(String channel) {
        if (CHANNELS.contains(channel)) {
            return Optional.empty();
        }
        if (channel.equalsIgnoreCase("telegram")) {
            return Optional.of(
                    "Channel 'telegram' is not supported because Telegram is blocked in Pakistan;"
                            + " use github or slack");
        }
        return Optional.of("Unknown channel '" + channel + "'; the channels are github and slack");
    }

    private static PolicyError at(int line, int column, String message) {
        return new PolicyError(Math.max(1, line), Math.max(1, column), message);
    }
}
