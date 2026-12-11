package io.supplyguard.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.store.Database;
import io.supplyguard.store.PolicyVersions;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T4.7, DSL-4, UC-5. Partitions: first start with no stored policy; valid reload; invalid reload
 * (syntax, meaning); restart after an invalid reload.
 */
@Tag("blackbox")
class PolicyHolderTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC);
    private static final String GOOD = "IF severity >= HIGH THEN pr\nIF severity >= LOW THEN log\n";
    @TempDir Path dir;

    @Test
    void dsl4_firstStartWithoutAPolicyHasNoneActive() {
        try (Database db = Database.open(dir.resolve("p.db"), CLOCK)) {
            assertEquals(Optional.empty(), new PolicyHolder(new PolicyVersions(db)).current());
        }
    }

    @Test
    void t47_invalidPolicyIsRejectedAndTheOldOneStaysActiveAlsoAfterRestart() {
        String activeHash;
        try (Database db = Database.open(dir.resolve("p.db"), CLOCK)) {
            PolicyHolder holder = new PolicyHolder(new PolicyVersions(db));
            PolicyHolder.ReloadResult first = holder.reload(GOOD);
            assertTrue(first.activated());
            activeHash = holder.current().orElseThrow().hash();
            PolicyHolder.ReloadResult bad =
                    holder.reload("IF severity >= HIGH pr\nIF colour == 1 THEN log");
            assertFalse(bad.activated());
            assertFalse(bad.errors().isEmpty());
            assertEquals(activeHash, holder.current().orElseThrow().hash());
        }
        try (Database db = Database.open(dir.resolve("p.db"), CLOCK)) {
            PolicyHolder restarted = new PolicyHolder(new PolicyVersions(db));
            assertEquals(activeHash, restarted.current().orElseThrow().hash());
        }
    }

    @Test
    void uc5_validReloadReplacesThePolicy() {
        try (Database db = Database.open(dir.resolve("p.db"), CLOCK)) {
            PolicyHolder holder = new PolicyHolder(new PolicyVersions(db));
            holder.reload(GOOD);
            assertTrue(holder.reload("IF cvss > 1 THEN ticket").activated());
            assertEquals(1, holder.current().orElseThrow().rules().size());
        }
    }
}
