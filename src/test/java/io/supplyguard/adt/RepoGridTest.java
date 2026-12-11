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
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. register: new, repeated; lookup: known, unknown; names: none, several (sorted); use:
 * one thread, many threads on one and on different repositories.
 */
@Tag("blackbox")
class RepoGridTest {
    private static Dependency dep(String name) {
        return new Dependency(Ecosystem.PYPI, name, "1.0", true, Optional.empty());
    }

    private static Finding finding(String id, String repo, Dependency d) {
        return new Finding(
                id,
                repo,
                "G",
                d,
                Reachability.UNKNOWN,
                Severity.LOW,
                OptionalDouble.empty(),
                Optional.empty(),
                List.of());
    }

    @Test
    void fr21_registerAndLookup() {
        RepoGrid grid = new RepoGrid();
        assertTrue(grid.register("me/b"));
        assertTrue(grid.register("me/a"));
        assertFalse(grid.register("me/a"));
        assertEquals(List.of("me/a", "me/b"), grid.names());
        assertTrue(grid.contains("me/a"));
        assertFalse(grid.contains("me/z"));
        assertEquals(2, grid.size());
    }

    @Test
    void fr21_unknownRepositoryIsRejected() {
        RepoGrid grid = new RepoGrid();
        assertThrows(IllegalArgumentException.class, () -> grid.snapshot("me/z"));
        assertThrows(IllegalArgumentException.class, () -> grid.recordAnalysed("me/z", "sha"));
    }

    @Test
    void t33_snapshotsAreIndependentCopies() {
        RepoGrid grid = new RepoGrid();
        grid.register("me/a");
        grid.setInventory("me/a", List.of(dep("x")));
        RepoSnapshot before = grid.snapshot("me/a");
        grid.setInventory("me/a", List.of());
        assertEquals(1, before.inventory().size());
        assertEquals(0, grid.snapshot("me/a").inventory().size());
        assertThrows(UnsupportedOperationException.class, () -> before.inventory().clear());
        assertThrows(UnsupportedOperationException.class, () -> grid.names().clear());
    }

    @Test
    void fr22_manyThreadsLoseNoUpdates() throws Exception {
        RepoGrid grid = new RepoGrid();
        grid.register("me/a");
        Dependency d = dep("x");
        grid.setInventory("me/a", List.of(d));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> done = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int base = t * 100;
            done.add(
                    pool.submit(
                            () -> {
                                for (int i = 0; i < 100; i++) {
                                    grid.openFinding("me/a", finding("f" + (base + i), "me/a", d));
                                }
                            }));
        }
        for (Future<?> f : done) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(800, grid.snapshot("me/a").openFindings().size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void t32_keyThatDiffersFromTheStateNameTripsCheckRep() throws ReflectiveOperationException {
        RepoGrid grid = new RepoGrid();
        grid.register("me/a");
        Field states = RepoGrid.class.getDeclaredField("states");
        states.setAccessible(true);
        Map<String, RepoState> map = (Map<String, RepoState>) states.get(grid);
        map.put("me/other", map.get("me/a"));
        assertThrows(AssertionError.class, grid::size);
    }
}
