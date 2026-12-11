package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** White-box. Partitions. corruption: two leased events of one repository, lease without owner. */
@Tag("whitebox")
class EventQueueRepTest {
    @TempDir Path dir;

    private static final String LEASED =
            "INSERT INTO events(dedup_key,type,repo,payload,status,lease_owner,lease_until)"
                    + " VALUES('%s','PUSH','me/x','{}','leased',%s,99999999999999)";

    @Test
    void t32_twoLeasedEventsOfOneRepositoryTripCheckRep() {
        try (Database db =
                Database.open(
                        dir.resolve("a.db"),
                        java.time.Clock.fixed(Instant.EPOCH, java.time.ZoneOffset.UTC))) {
            EventQueue queue = new EventQueue(db);
            db.executeRaw(String.format(LEASED, "k1", "'w1'"));
            db.executeRaw(String.format(LEASED, "k2", "'w2'"));
            assertThrows(AssertionError.class, () -> queue.count(EventQueue.Status.QUEUED));
        }
    }

    @Test
    void t32_leaseWithoutOwnerTripsCheckRep() {
        try (Database db =
                Database.open(
                        dir.resolve("b.db"),
                        java.time.Clock.fixed(Instant.EPOCH, java.time.ZoneOffset.UTC))) {
            EventQueue queue = new EventQueue(db);
            db.executeRaw(String.format(LEASED, "k1", "NULL"));
            assertThrows(AssertionError.class, () -> queue.claim("w"));
        }
    }
}
