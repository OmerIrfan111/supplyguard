package io.supplyguard.github;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Partitions. head branch: under supplyguard/, other, bare prefix; head versus base: different.
 * Client operations: none may merge or push.
 */
@Tag("whitebox")
class GitHubSafetyTest {

    @ParameterizedTest
    @ValueSource(strings = {"main", "feature/x", "supplyguard/", "Supplyguard/x"})
    void nfr3_pullRequestsOnlyComeFromAgentBranches(String head) {
        assertThrows(
                IllegalArgumentException.class,
                () -> new NewPullRequest("me/demo", head, "main", "t", "b"));
    }

    @Test
    void nfr3_agentBranchIsAccepted() {
        assertDoesNotThrow(
                () -> new NewPullRequest("me/demo", "supplyguard/f1", "main", "t", "b"));
    }

    @Test
    void nfr3_clientOffersNoMergeOrPushOperation() {
        var names =
                Arrays.stream(GitHubClient.class.getMethods())
                        .map(m -> m.getName().toLowerCase(Locale.ROOT))
                        .toList();
        assertTrue(names.contains("openpullrequest"), names.toString());
        assertTrue(names.stream().noneMatch(n -> n.contains("merge") || n.contains("push")));
    }
}
