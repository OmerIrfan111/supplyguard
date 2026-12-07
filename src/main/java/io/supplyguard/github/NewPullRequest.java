package io.supplyguard.github;

import io.supplyguard.core.Checks;
import java.util.Objects;

/**
 * A pull request the agent wants to open. Immutable. Its head is always an agent branch, so it can
 * never come from the default branch.
 *
 * @param repo repository as owner/name
 * @param head branch with the change, under {@value #BRANCH_PREFIX}
 * @param base branch to merge into after human review
 * @param title title
 * @param body explanation (NFR-9)
 */
public record NewPullRequest(String repo, String head, String base, String title, String body) {
    /** Every branch the agent creates starts with this. */
    public static final String BRANCH_PREFIX = "supplyguard/";

    /**
     * Validates.
     *
     * @param repo repository
     * @param head branch with the change
     * @param base target branch
     * @param title title
     * @param body explanation
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if a text is blank, repo is not owner/name, head is not an
     *     agent branch, or base is one
     * @requires true
     * @ensures head() differs from base()
     */
    public NewPullRequest {
        Checks.repository(repo);
        Objects.requireNonNull(head, "head");
        Checks.text(base, "base");
        Checks.text(title, "title");
        Checks.text(body, "body");
        if (!head.startsWith(BRANCH_PREFIX) || head.length() == BRANCH_PREFIX.length()) {
            throw new IllegalArgumentException("head must be a branch under " + BRANCH_PREFIX);
        }
        if (base.startsWith(BRANCH_PREFIX)) {
            throw new IllegalArgumentException("base must not be an agent branch");
        }
    }
}
