package io.supplyguard.store;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Outcome;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The permanent, append-only record of decisions and actions (FR-20).
 *
 * <p>Abstraction function: AF(table audit) = the sequence of audit records in the order they were
 * appended.
 *
 * <p>Rep invariant: the two triggers that refuse updates and deletes exist, so rows can never
 * change once written.
 *
 * <p>Safety from rep exposure: the representation is rows in the database; only immutable records
 * are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held, with checkRep
 * inside it, at the start and at the end.
 */
public final class AuditStore {
    private final Database db;

    /**
     * Creates a store over a database.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public AuditStore(Database db) {
        this.db = Objects.requireNonNull(db, "db");
        db.locked(c -> checkRep(c));
    }

    /**
     * Appends a record.
     *
     * @param record what to keep
     * @return its sequence number, larger than every earlier one
     * @throws NullPointerException if record is null
     * @requires the record contains no secret
     * @ensures the record is stored unchanged, committed before return
     */
    public long append(AuditRecord record) {
        Objects.requireNonNull(record, "record");
        return db.inTransaction(
                c -> {
                    assert checkRep(c);
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO audit(time,event_id,repo,finding_id,input_json,policy_hash,"
                                            + "rule_lines,llm_proposal,action,outcome,detail)"
                                            + " VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
                        ps.setLong(1, record.time().toEpochMilli());
                        ps.setString(2, record.eventId());
                        ps.setString(3, record.repo());
                        ps.setString(4, record.findingId());
                        ps.setString(5, record.inputJson());
                        ps.setString(6, record.policyHash());
                        ps.setString(
                                7,
                                String.join(
                                        ",",
                                        record.ruleLines().stream().map(String::valueOf).toList()));
                        ps.setString(8, record.llmProposal().orElse(null));
                        ps.setString(9, record.action().name());
                        ps.setString(10, record.outcome().name());
                        ps.setString(11, record.detail());
                        ps.executeUpdate();
                    }
                    try (Statement s = c.createStatement();
                            ResultSet rs = s.executeQuery("SELECT last_insert_rowid()")) {
                        rs.next();
                        long id = rs.getLong(1);
                        assert checkRep(c);
                        return id;
                    }
                });
    }

    /**
     * Reads one record.
     *
     * @param id a sequence number
     * @return the record, or empty if there is none with that number
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<AuditRecord> get(long id) {
        return query("SELECT * FROM audit WHERE id=?", id).stream().findFirst();
    }

    /**
     * Lists the latest records.
     *
     * @param limit the most records to return
     * @return up to limit records, newest first, as an unmodifiable list
     * @throws IllegalArgumentException if limit is negative
     * @requires true
     * @ensures nothing is mutated
     */
    public List<AuditRecord> list(int limit) {
        if (limit < 0) {
            throw new IllegalArgumentException("limit must not be negative");
        }
        return query("SELECT * FROM audit ORDER BY id DESC LIMIT ?", limit);
    }

    /**
     * Lists the records written in a time range, oldest first.
     *
     * @param from start, inclusive
     * @param to end, exclusive
     * @return the records, as an unmodifiable list
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is mutated
     */
    public List<AuditRecord> between(Instant from, Instant to) {
        long a = from.toEpochMilli();
        long b = to.toEpochMilli();
        return db.locked(
                c -> {
                    assert checkRep(c);
                    List<AuditRecord> rows = new ArrayList<>();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT * FROM audit WHERE time>=? AND time<? ORDER BY id")) {
                        ps.setLong(1, a);
                        ps.setLong(2, b);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                rows.add(read(rs));
                            }
                        }
                    }
                    assert checkRep(c);
                    return List.copyOf(rows);
                });
    }

    private List<AuditRecord> query(String sql, long parameter) {
        return db.locked(
                c -> {
                    assert checkRep(c);
                    List<AuditRecord> rows = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        ps.setLong(1, parameter);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                rows.add(read(rs));
                            }
                        }
                    }
                    assert checkRep(c);
                    return List.copyOf(rows);
                });
    }

    private static AuditRecord read(ResultSet rs) throws SQLException {
        String lines = rs.getString("rule_lines");
        List<Integer> ruleLines =
                lines.isEmpty()
                        ? List.of()
                        : Arrays.stream(lines.split(",")).map(Integer::valueOf).toList();
        return new AuditRecord(
                Instant.ofEpochMilli(rs.getLong("time")),
                rs.getString("event_id"),
                rs.getString("repo"),
                rs.getString("finding_id"),
                rs.getString("input_json"),
                rs.getString("policy_hash"),
                ruleLines,
                Optional.ofNullable(rs.getString("llm_proposal")),
                ActionType.valueOf(rs.getString("action")),
                Outcome.valueOf(rs.getString("outcome")),
                rs.getString("detail"));
    }

    private static boolean checkRep(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
                ResultSet rs =
                        s.executeQuery(
                                "SELECT COUNT(*) FROM sqlite_master WHERE type='trigger'"
                                        + " AND name IN ('audit_no_update','audit_no_delete')")) {
            rs.next();
            assert rs.getInt(1) == 2;
        }
        return true;
    }
}
