package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Shows the aliasing risk of returning an internal list, then the fix used in the project.
 * Partitions. holder: leaky (returns its own list), safe (RepoState).
 */
@Tag("whitebox")
class AliasingTest {
    /** The mistake: hands out its own mutable list. */
    private static final class LeakyInventory {
        private final List<Dependency> items = new ArrayList<>();

        List<Dependency> items() {
            return items;
        }
    }

    private static final Dependency D =
            new Dependency(Ecosystem.NPM, "a", "1.0.0", true, Optional.empty());

    @Test
    void mut_leakyHolderIsChangedFromOutside() {
        LeakyInventory leaky = new LeakyInventory();
        leaky.items().add(D);
        leaky.items().clear();
        assertEquals(0, leaky.items().size());
    }

    @Test
    void mut_repoStateReturnsCopiesSoOutsideChangesFail() {
        RepoState state = new RepoState("me/x");
        state.setInventory(List.of(D));
        assertThrows(UnsupportedOperationException.class, () -> state.inventory().clear());
        assertEquals(List.of(D), state.inventory());
    }
}
