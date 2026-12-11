package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.ServiceException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Partitions. audit: append, read by id, list newest first with limit, update, delete, reopen, with
 * and without model proposal and rule lines; ledger: new key, repeated key, done with and without
 * address, unknown key, blank key, reopen. Boundary values: limit 0 and 1; empty ledger.
 */
@Tag("blackbox")
class AuditAndLedgerTest {
    private static final Instant T0 = Instant.parse("2026-12-11T10:00:00.123Z");
    @TempDir Path dir;
    private Database db;

    @BeforeEach
    void open() {
        db = Database.open(dir.resolve("sg.db"), Clock.fixed(T0, ZoneOffset.UTC));
    }

    @AfterEach
    void close() {
        db.close();
    }

    private static AuditRecord audit(String finding, List<Integer> lines, Optional<String> llm) {
        return new AuditRecord(
                T0,
                "e1",
                "me/x",
                finding,
                "{\"k\":\"v\"}",
                "hash",
                lines,
                llm,
                ActionType.OPEN_FIX_PR,
                Outcome.SUCCEEDED,
                "opened");
    }

    @Test
    void fr20_appendedRecordsAreReadBackUnchanged() {
        AuditStore store = new AuditStore(db);
        long one = store.append(audit("f1", List.of(1, 4), Optional.of("pr")));
        long two = store.append(audit("f2", List.of(), Optional.empty()));
        assertTrue(two > one);
        assertEquals(audit("f1", List.of(1, 4), Optional.of("pr")), store.get(one).orElseThrow());
        assertEquals(audit("f2", List.of(), Optional.empty()), store.get(two).orElseThrow());
        assertEquals(Optional.empty(), store.get(999));
    }

    @Test
    void fr20_listIsNewestFirstAndLimited() {
        AuditStore store = new AuditStore(db);
        store.append(audit("f1", List.of(), Optional.empty()));
        store.append(audit("f2", List.of(), Optional.empty()));
        assertEquals(
                List.of("f2", "f1"), store.list(10).stream().map(AuditRecord::findingId).toList());
        assertEquals(List.of("f2"), store.list(1).stream().map(AuditRecord::findingId).toList());
        assertEquals(List.of(), store.list(0));
        assertThrows(IllegalArgumentException.class, () -> store.list(-1));
    }

    @Test
    void t36_auditRowsCannotBeChangedOrDeleted() {
        new AuditStore(db).append(audit("f1", List.of(), Optional.empty()));
        ServiceException update =
                assertThrows(
                        ServiceException.class, () -> db.executeRaw("UPDATE audit SET detail='x'"));
        assertTrue(update.getMessage().contains("append-only"), update.getMessage());
        assertThrows(ServiceException.class, () -> db.executeRaw("DELETE FROM audit"));
        assertEquals(1, new AuditStore(db).list(10).size());
    }

    @Test
    void nfr2_auditRowsSurviveARestart() {
        new AuditStore(db).append(audit("f1", List.of(2), Optional.empty()));
        db.close();
        db = Database.open(dir.resolve("sg.db"), Clock.fixed(T0, ZoneOffset.UTC));
        assertEquals(1, new AuditStore(db).list(10).size());
    }

    @Test
    void t32_removedTriggerTripsCheckRep() {
        AuditStore store = new AuditStore(db);
        db.executeRaw("DROP TRIGGER audit_no_delete");
        assertThrows(AssertionError.class, () -> store.list(1));
    }

    @Test
    void fr22_aKeyIsRecordedOnceAndFinishedOnce() {
        ActionLedger ledger = new ActionLedger(db);
        assertEquals(List.of(), ledger.unfinished());
        assertTrue(ledger.tryRecord("OPEN_FIX_PR:f1", ActionType.OPEN_FIX_PR));
        assertFalse(ledger.tryRecord("OPEN_FIX_PR:f1", ActionType.OPEN_FIX_PR));
        assertEquals(Optional.of(ActionLedger.State.STARTED), ledger.state("OPEN_FIX_PR:f1"));
        assertEquals(List.of("OPEN_FIX_PR:f1"), ledger.unfinished());
        ledger.markDone("OPEN_FIX_PR:f1", Optional.of("https://github.com/me/x/pull/1"));
        assertEquals(Optional.of(ActionLedger.State.DONE), ledger.state("OPEN_FIX_PR:f1"));
        assertEquals(Optional.of("https://github.com/me/x/pull/1"), ledger.url("OPEN_FIX_PR:f1"));
        assertEquals(List.of(), ledger.unfinished());
        assertEquals(Optional.empty(), ledger.state("other"));
    }

    @Test
    void nfr2_unfinishedActionsAreListedAfterARestart() {
        new ActionLedger(db).tryRecord("SEND_ALERT:f1:SLACK", ActionType.SEND_ALERT);
        db.close();
        db = Database.open(dir.resolve("sg.db"), Clock.fixed(T0, ZoneOffset.UTC));
        assertEquals(List.of("SEND_ALERT:f1:SLACK"), new ActionLedger(db).unfinished());
    }

    @Test
    void nfr6_ledgerRejectsBadInput() {
        ActionLedger ledger = new ActionLedger(db);
        assertThrows(
                IllegalArgumentException.class, () -> ledger.tryRecord(" ", ActionType.WRITE_LOG));
        assertThrows(NullPointerException.class, () -> ledger.tryRecord("k", null));
        assertThrows(
                IllegalArgumentException.class, () -> ledger.markDone("unknown", Optional.empty()));
        assertThrows(
                IllegalArgumentException.class,
                () -> ledger.markDone("k", Optional.of("http://x")));
    }

    @Test
    void t32_blankKeyTripsCheckRep() {
        ActionLedger ledger = new ActionLedger(db);
        db.executeRaw(
                "INSERT INTO actions(action_key,type,state) VALUES(' ','WRITE_LOG','started')");
        assertThrows(AssertionError.class, ledger::unfinished);
    }
}
