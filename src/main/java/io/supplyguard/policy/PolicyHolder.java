package io.supplyguard.policy;

import io.supplyguard.store.PolicyVersions;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The active policy, swapped atomically on reload (UC-5, DSL-4). An invalid new policy is refused
 * and the old one stays active, also after a restart, because only valid policies are stored.
 *
 * <p>Abstraction function: AF(active, versions) = the policy decisions use now, or none if no valid
 * policy was ever loaded.
 *
 * <p>Rep invariant: active holds empty or a policy whose hash equals that of the latest stored
 * version, and whose rules pass {@link PolicyValidator}.
 *
 * <p>Safety from rep exposure: {@link Policy} is immutable, so returning it shares nothing mutable;
 * versions is private and never returned.
 *
 * <p>Thread safety: readers call {@link #current} without locking and see either the old or the new
 * policy, never a mix, because the reference is swapped in one step. {@link #reload} is
 * synchronized so the stored history and the reference change together.
 */
public final class PolicyHolder {
    private final PolicyVersions versions;
    private final AtomicReference<Optional<Policy>> active;

    /**
     * What a reload did.
     *
     * @param activated whether the new policy is now active
     * @param errors the problems that stopped it, empty when activated
     */
    public record ReloadResult(boolean activated, List<PolicyError> errors) {
        /**
         * Validates and copies.
         *
         * @param activated whether the new policy is now active
         * @param errors the problems that stopped it
         * @throws IllegalArgumentException if activated is true exactly when errors is non-empty
         * @requires true
         * @ensures activated() is true if and only if errors() is empty
         */
        public ReloadResult {
            errors = List.copyOf(errors);
            if (activated != errors.isEmpty()) {
                throw new IllegalArgumentException("Activated exactly when there is no error");
            }
        }
    }

    /**
     * Loads the last valid policy from the store.
     *
     * @param versions the stored policy history
     * @throws NullPointerException if versions is null
     * @throws IllegalStateException if the stored policy no longer compiles
     * @requires true
     * @ensures current() is the latest stored policy, or empty if none is stored
     */
    public PolicyHolder(PolicyVersions versions) {
        this.versions = Objects.requireNonNull(versions, "versions");
        Optional<Policy> loaded =
                versions.latest()
                        .map(
                                stored ->
                                        PolicyCompiler.compile(stored.text())
                                                .policy()
                                                .orElseThrow(
                                                        () ->
                                                                new IllegalStateException(
                                                                        "The stored policy "
                                                                                + stored.hash()
                                                                                + " no longer compiles")));
        this.active = new AtomicReference<>(loaded);
        assert checkRep();
    }

    /**
     * Gives the active policy.
     *
     * @return the policy, or empty if no valid policy was ever loaded
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<Policy> current() {
        return active.get();
    }

    /**
     * Tries to activate new policy text.
     *
     * @param text the new policy file's content
     * @return whether it was activated, and if not, why
     * @throws NullPointerException if text is null
     * @requires true
     * @ensures if the text is valid it is stored and becomes current(); otherwise current() is
     *     unchanged
     */
    public synchronized ReloadResult reload(String text) {
        assert checkRep();
        ParseResult result = PolicyCompiler.compile(text);
        if (result.policy().isEmpty()) {
            assert checkRep();
            return new ReloadResult(false, result.errors());
        }
        Policy policy = result.policy().get();
        versions.activate(policy.hash(), text);
        active.set(Optional.of(policy));
        assert checkRep();
        return new ReloadResult(true, List.of());
    }

    private boolean checkRep() {
        Optional<Policy> policy = active.get();
        Optional<String> stored = versions.latest().map(PolicyVersions.Stored::hash);
        assert policy.map(Policy::hash).equals(stored);
        assert policy.map(p -> PolicyValidator.check(p.rules()).isEmpty()).orElse(true);
        return true;
    }
}
