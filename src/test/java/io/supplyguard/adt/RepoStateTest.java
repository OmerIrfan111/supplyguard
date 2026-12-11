package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. inventory: empty, replaced, shrunk below an open finding; finding: package in the
 * inventory, package missing, other repository, repeated id; close: known id, unknown id; sha:
 * valid, blank. Boundary values: empty inventory, finding whose package was just removed.
 */
@Tag("blackbox")
class RepoStateTest {
    private static final Dependency A =
            new Dependency(Ecosystem.NPM, "a", "1.0.0", true, Optional.empty());
    private static final Dependency B =
            new Dependency(Ecosystem.NPM, "b", "2.0.0", true, Optional.empty());

    private static Finding finding(String id, String repo, Dependency d) {
        return new Finding(
                id,
                repo,
                "GHSA-x",
                d,
                Reachability.UNKNOWN,
                Severity.HIGH,
                OptionalDouble.empty(),
                Optional.empty(),
                List.of());
    }

    @Test
    void fr6_newStateIsEmpty() {
        RepoState state = new RepoState("me/x");
        assertEquals("me/x", state.name());
        assertEquals(List.of(), state.inventory());
        assertEquals(List.of(), state.openFindings());
        assertEquals(Optional.empty(), state.lastAnalysedSha());
    }

    @Test
    void fr6_openFindingNeedsItsPackageInTheInventory() {
        RepoState state = new RepoState("me/x");
        assertThrows(
                IllegalArgumentException.class, () -> state.openFinding(finding("f1", "me/x", A)));
        state.setInventory(List.of(A));
        assertTrue(state.openFinding(finding("f1", "me/x", A)));
        assertFalse(state.openFinding(finding("f1", "me/x", A)));
        assertEquals(1, state.openFindings().size());
    }

    @Test
    void fr6_findingOfAnotherRepositoryIsRejected() {
        RepoState state = new RepoState("me/x");
        state.setInventory(List.of(A));
        assertThrows(
                IllegalArgumentException.class, () -> state.openFinding(finding("f1", "me/y", A)));
    }

    @Test
    void fr6_shrinkingTheInventoryClosesFindingsOfRemovedPackages() {
        RepoState state = new RepoState("me/x");
        state.setInventory(List.of(A, B));
        state.openFinding(finding("f1", "me/x", A));
        state.openFinding(finding("f2", "me/x", B));
        assertEquals(1, state.setInventory(List.of(B)));
        assertEquals(List.of("f2"), state.openFindings().stream().map(Finding::id).toList());
        assertEquals(0, state.setInventory(List.of()) - 1);
        assertEquals(List.of(), state.openFindings());
    }

    @Test
    void fr6_closeReportsWhetherTheFindingWasOpen() {
        RepoState state = new RepoState("me/x");
        state.setInventory(List.of(A));
        state.openFinding(finding("f1", "me/x", A));
        assertTrue(state.closeFinding("f1"));
        assertFalse(state.closeFinding("f1"));
    }

    @Test
    void fr3_analysedShaIsRememberedAndMustNotBeBlank() {
        RepoState state = new RepoState("me/x");
        state.recordAnalysed("abc123");
        assertEquals(Optional.of("abc123"), state.lastAnalysedSha());
        assertThrows(IllegalArgumentException.class, () -> state.recordAnalysed(" "));
    }

    @Test
    void nfr6_badNamesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RepoState("nope"));
        assertThrows(NullPointerException.class, () -> new RepoState(null));
    }

    @Test
    void t33_changingPassedInOrReturnedCollectionsLeavesTheStateUnchanged() {
        List<Dependency> input = new ArrayList<>(List.of(A));
        RepoState state = new RepoState("me/x");
        state.setInventory(input);
        input.clear();
        assertEquals(List.of(A), state.inventory());
        assertThrows(UnsupportedOperationException.class, () -> state.inventory().clear());
        assertThrows(UnsupportedOperationException.class, () -> state.openFindings().clear());
        RepoSnapshot snapshot = state.snapshot();
        state.setInventory(List.of());
        assertEquals(List.of(A), snapshot.inventory());
    }
}
