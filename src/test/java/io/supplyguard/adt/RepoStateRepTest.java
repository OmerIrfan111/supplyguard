package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** White-box. Partitions. corruption: finding whose package is not in the inventory. */
@Tag("whitebox")
class RepoStateRepTest {
    @Test
    @SuppressWarnings("unchecked")
    void t32_findingWithoutInventoryPackageTripsCheckRep() throws ReflectiveOperationException {
        RepoState state = new RepoState("me/x");
        Dependency d = new Dependency(Ecosystem.NPM, "a", "1.0.0", true, Optional.empty());
        state.setInventory(List.of(d));
        state.openFinding(
                new Finding(
                        "f1",
                        "me/x",
                        "G",
                        d,
                        Reachability.UNKNOWN,
                        Severity.LOW,
                        OptionalDouble.empty(),
                        Optional.empty(),
                        List.of()));
        Field inventory = RepoState.class.getDeclaredField("inventory");
        inventory.setAccessible(true);
        ((Set<Dependency>) inventory.get(state)).clear();
        assertThrows(AssertionError.class, state::openFindings);
        Field findings = RepoState.class.getDeclaredField("findings");
        findings.setAccessible(true);
        assertThrows(AssertionError.class, () -> state.name());
        ((Map<String, Finding>) findings.get(state)).clear();
        state.name();
    }
}
