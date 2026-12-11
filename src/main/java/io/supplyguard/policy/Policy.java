package io.supplyguard.policy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * A checked policy: rules in file order. Immutable.
 *
 * <p>Abstraction function: AF(rules, hash) = the decision procedure "run rules top to bottom; the
 * first match wins unless it says CONTINUE", identified by hash.
 *
 * <p>Rep invariant: rules is non-empty and passes {@link PolicyValidator} with no error; hash is 64
 * lower-case hexadecimal digits.
 *
 * <p>Safety from rep exposure: rules is an unmodifiable copy of immutable rules.
 *
 * <p>Thread safety: immutable.
 *
 * @param rules the rules, in file order
 * @param hash SHA-256 of the policy text, in hexadecimal, recorded with every decision (DSL-4)
 */
public record Policy(List<Rule> rules, String hash) {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

    /**
     * Validates and copies.
     *
     * @param rules the rules
     * @param hash SHA-256 of the text
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if rules break the language's checks or hash is malformed
     * @requires true
     * @ensures the rep invariant holds
     */
    public Policy {
        rules = List.copyOf(rules);
        if (!HASH.matcher(hash).matches()) {
            throw new IllegalArgumentException("hash is 64 hexadecimal digits");
        }
        List<PolicyError> errors = PolicyValidator.check(rules);
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException("Invalid policy: " + errors.get(0));
        }
    }
}
