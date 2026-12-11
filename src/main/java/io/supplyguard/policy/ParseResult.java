package io.supplyguard.policy;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What compiling policy text gave. Immutable.
 *
 * @param policy the policy, present exactly when there is no error
 * @param errors every problem found, in position order
 * @param channels the alert channel names the text uses, as written
 */
public record ParseResult(Optional<Policy> policy, List<PolicyError> errors, Set<String> channels) {
    /**
     * Validates and copies.
     *
     * @param policy the policy, if valid
     * @param errors the problems
     * @param channels the channel names used
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if policy is present exactly when errors is non-empty
     * @requires true
     * @ensures policy() is present if and only if errors() is empty
     */
    public ParseResult {
        errors = List.copyOf(errors.stream().sorted().toList());
        channels = Set.copyOf(channels);
        if (policy.isPresent() != errors.isEmpty()) {
            throw new IllegalArgumentException("A policy exists exactly when there is no error");
        }
    }
}
