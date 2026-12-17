package io.supplyguard.store;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.supplyguard.core.EventType;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.TelemetryRecord;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The durable queue of pending work (FR-3, FR-4, NFR-2).
 *
 * <p>Abstraction function: AF(table events) = the set of events the agent has accepted, each with a
 * state: queued (waiting), leased (a worker has it for a limited time), done, or dead (failed five
 * times). Two records with the same dedup key are one event.
 *
 * <p>Rep invariant: no two leased events belong to the same repository; every leased event has an
 * owner and an expiry; attempts are between 0 and {@value #MAX_ATTEMPTS}. (Key uniqueness is
 * enforced by the table.)
 *
 * <p>Safety from rep exposure: the representation is rows in the database; callers only receive
 * immutable records.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held, and checkRep runs
 * inside it, at the start and at the end.
 */
public final class EventQueue {
    /** Longest time a worker may keep an event without renewing. */
    static final Duration LEASE = Duration.ofMinutes(5);

    /** Failed or crashed attempts after which an event becomes dead. */
    public static final int MAX_ATTEMPTS = 5;

    private static final long MAX_BACKOFF_SECONDS = 300;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The state of an event. */
    public enum Status {
        /** Waiting for a worker. */
        QUEUED,
        /** Held by a worker. */
        LEASED,
        /** Finished. */
        DONE,
        /** Failed too often; an operator must look. */
        DEAD
    }

    /**
     * A worker's temporary right to process one event.
     *
     * @param eventId database identifier of the event
     * @param record the event's data
     * @param owner the worker that holds the lease
     * @param until when the lease expires unless renewed
     */
    public record Lease(long eventId, TelemetryRecord record, String owner, Instant until) {
        /**
         * Validates.
         *
         * @param eventId database identifier of the event
         * @param record the event's data
         * @param owner the worker that holds the lease
         * @param until when the lease expires
         * @throws NullPointerException if an argument is null
         * @throws IllegalArgumentException if owner is blank
         * @requires true
         * @ensures owner() is not blank
         */
        public Lease {
            Objects.requireNonNull(record, "record");
            if (Objects.requireNonNull(owner, "owner").isBlank()) {
                throw new IllegalArgumentException("owner must not be blank");
            }
            Objects.requireNonNull(until, "until");
        }
    }

    private final Database db;

    /**
     * Creates a queue over a database.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the queue shares db's lock with the other stores
     */
    public EventQueue(Database db) {
        this.db = Objects.requireNonNull(db, "db");
        db.locked(c -> checkRep(c));
    }

    /**
     * Computes the key that makes repeated deliveries one event (FR-4).
     *
     * @param r the record
     * @return repository and kind plus the commit (push), number and commit (pull request) or
     *     advisory, package, version and hash (advisory); the record id stands in for a missing
     *     attribute
     * @throws NullPointerException if r is null
     * @requires true
     * @ensures equal for records that describe the same occurrence
     */
    public static String dedupKey(TelemetryRecord r) {
        Map<String, String> a = r.attributes();
        return switch (r.type()) {
            case PUSH -> r.repo() + "|push|" + a.getOrDefault("sha", r.id());
            case PULL_REQUEST ->
                    r.repo()
                            + "|pr|"
                            + a.getOrDefault("number", r.id())
                            + "|"
                            + a.getOrDefault("sha", "");
            case ADVISORY ->
                    String.join(
                            "|",
                            r.repo(),
                            "advisory",
                            a.getOrDefault("advisory", r.id()),
                            a.getOrDefault("package", ""),
                            a.getOrDefault("version", ""),
                            a.getOrDefault("hash", ""));
        };
    }

    /**
     * Adds an event unless one with the same key exists.
     *
     * @param record the event
     * @return true if it was added, false if it duplicated an earlier event
     * @throws NullPointerException if record is null
     * @throws ServiceException if the database fails
     * @requires true
     * @ensures exactly one event with this key exists afterwards; the answer was committed before
     *     return
     */
    public boolean enqueue(TelemetryRecord record) {
        Objects.requireNonNull(record, "record");
        return write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT OR IGNORE INTO events(dedup_key,type,repo,payload,status)"
                                            + " VALUES(?,?,?,?,'queued')")) {
                        ps.setString(1, dedupKey(record));
                        ps.setString(2, record.type().name());
                        ps.setString(3, record.repo());
                        ps.setString(4, toJson(record));
                        return ps.executeUpdate() == 1;
                    }
                });
    }

    /**
     * Gives the oldest event that may be processed now.
     *
     * <p>Events whose lease expired return to the queue first. An event is skipped while an earlier
     * event of the same repository is queued or leased, so each repository is handled by one worker
     * at a time and in order.
     *
     * @param owner name of the worker
     * @return a lease of five minutes, or empty if nothing may be processed now
     * @throws NullPointerException if owner is null
     * @throws IllegalArgumentException if owner is blank
     * @throws ServiceException if the database fails
     * @requires true
     * @ensures the event is leased to owner and its attempt count rose by one
     */
    public Optional<Lease> claim(String owner) {
        if (Objects.requireNonNull(owner, "owner").isBlank()) {
            throw new IllegalArgumentException("owner must not be blank");
        }
        return write(
                c -> {
                    long now = db.now().toEpochMilli();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET status=CASE WHEN attempts>=? THEN 'dead' ELSE 'queued' END,"
                                            + " lease_owner=NULL, lease_until=NULL"
                                            + " WHERE status='leased' AND lease_until<=?")) {
                        ps.setInt(1, MAX_ATTEMPTS);
                        ps.setLong(2, now);
                        ps.executeUpdate();
                    }
                    long id;
                    String payload;
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT id,payload FROM events e WHERE e.status='queued' AND e.next_try_at<=?"
                                            + " AND NOT EXISTS (SELECT 1 FROM events o WHERE o.repo=e.repo"
                                            + " AND o.id<e.id AND o.status IN ('queued','leased'))"
                                            + " ORDER BY e.id LIMIT 1")) {
                        ps.setLong(1, now);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) {
                                return Optional.<Lease>empty();
                            }
                            id = rs.getLong(1);
                            payload = rs.getString(2);
                        }
                    }
                    Instant until = db.now().plus(LEASE);
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET status='leased', lease_owner=?, lease_until=?,"
                                            + " attempts=attempts+1 WHERE id=?")) {
                        ps.setString(1, owner);
                        ps.setLong(2, until.toEpochMilli());
                        ps.setLong(3, id);
                        ps.executeUpdate();
                    }
                    return Optional.of(new Lease(id, fromJson(payload), owner, until));
                });
    }

    /**
     * Releases every lease at startup, so events that a stopped or crashed run was holding are
     * processed again without waiting for their leases to expire (NFR-2). Only one process may use
     * the database, so at startup no lease can belong to a live worker.
     *
     * @return how many events were released
     * @throws ServiceException if the database fails
     * @requires no worker of this process holds a lease
     * @ensures no event is leased; an event that has used all its attempts becomes dead, the others
     *     are queued with their attempt count unchanged
     */
    public int recover() {
        return write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET status=CASE WHEN attempts>=? THEN 'dead' ELSE 'queued' END,"
                                            + " lease_owner=NULL, lease_until=NULL WHERE status='leased'")) {
                        ps.setInt(1, MAX_ATTEMPTS);
                        return ps.executeUpdate();
                    }
                });
    }

    /**
     * Extends a lease by five minutes from now.
     *
     * @param lease the lease being held
     * @throws NullPointerException if lease is null
     * @throws IllegalStateException if the lease was lost, finished or belongs to another worker
     * @throws ServiceException if the database fails
     * @requires true
     * @ensures the event stays leased to the same owner until five minutes from now
     */
    public void renew(Lease lease) {
        Objects.requireNonNull(lease, "lease");
        write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET lease_until=? WHERE id=? AND status='leased' AND lease_owner=?")) {
                        ps.setLong(1, db.now().plus(LEASE).toEpochMilli());
                        ps.setLong(2, lease.eventId());
                        ps.setString(3, lease.owner());
                        requireOne(ps.executeUpdate());
                    }
                    return null;
                });
    }

    /**
     * Marks an event finished.
     *
     * @param lease the lease being held
     * @throws NullPointerException if lease is null
     * @throws IllegalStateException if the lease was lost, finished or belongs to another worker
     * @throws ServiceException if the database fails
     * @requires true
     * @ensures the event is done and will not be claimed again
     */
    public void complete(Lease lease) {
        Objects.requireNonNull(lease, "lease");
        write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET status='done', lease_owner=NULL, lease_until=NULL"
                                            + " WHERE id=? AND status='leased' AND lease_owner=?")) {
                        ps.setLong(1, lease.eventId());
                        ps.setString(2, lease.owner());
                        requireOne(ps.executeUpdate());
                    }
                    return null;
                });
    }

    /**
     * Reports that processing failed.
     *
     * <p>The event returns to the queue after a back-off of 2, 4, 8, ... seconds (at most 300), or
     * becomes dead after the fifth attempt.
     *
     * @param lease the lease being held
     * @param reason what went wrong
     * @return true if the event is now dead, so that an operator alert is due
     * @throws NullPointerException if an argument is null
     * @throws IllegalStateException if the lease was lost, finished or belongs to another worker
     * @throws ServiceException if the database fails
     * @requires reason contains no secret
     * @ensures the lease is released
     */
    public boolean fail(Lease lease, String reason) {
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(reason, "reason");
        return write(
                c -> {
                    int attempts;
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT attempts FROM events WHERE id=? AND status='leased' AND lease_owner=?")) {
                        ps.setLong(1, lease.eventId());
                        ps.setString(2, lease.owner());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) {
                                throw new IllegalStateException("The lease is no longer held");
                            }
                            attempts = rs.getInt(1);
                        }
                    }
                    boolean dead = attempts >= MAX_ATTEMPTS;
                    long delay = Math.min(MAX_BACKOFF_SECONDS, 1L << attempts);
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE events SET status=?, lease_owner=NULL, lease_until=NULL,"
                                            + " next_try_at=?, last_error=? WHERE id=?")) {
                        ps.setString(1, dead ? "dead" : "queued");
                        ps.setLong(2, db.now().plusSeconds(delay).toEpochMilli());
                        ps.setString(3, reason);
                        ps.setLong(4, lease.eventId());
                        ps.executeUpdate();
                    }
                    return dead;
                });
    }

    /**
     * Counts events in a state.
     *
     * @param status the state
     * @return how many events are in it
     * @throws NullPointerException if status is null
     * @throws ServiceException if the database fails
     * @requires true
     * @ensures nothing is mutated
     */
    public int count(Status status) {
        Objects.requireNonNull(status, "status");
        return db.locked(
                c -> {
                    assert checkRep(c);
                    try (PreparedStatement ps =
                            c.prepareStatement("SELECT COUNT(*) FROM events WHERE status=?")) {
                        ps.setString(1, status.name().toLowerCase(Locale.ROOT));
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            int n = rs.getInt(1);
                            assert checkRep(c);
                            return n;
                        }
                    }
                });
    }

    /**
     * Tells whether an event, or an equal earlier one, was stored.
     *
     * @param record the event
     * @return true if its de-duplication key is in the queue, whatever its status
     * @throws NullPointerException if record is null
     * @requires true
     * @ensures nothing is mutated; true after {@link #enqueue} of the same event
     */
    public boolean knows(TelemetryRecord record) {
        Objects.requireNonNull(record, "record");
        return db.locked(
                c -> {
                    assert checkRep(c);
                    try (PreparedStatement ps =
                            c.prepareStatement("SELECT 1 FROM events WHERE dedup_key=?")) {
                        ps.setString(1, dedupKey(record));
                        try (ResultSet rs = ps.executeQuery()) {
                            boolean known = rs.next();
                            assert checkRep(c);
                            return known;
                        }
                    }
                });
    }

    private <T> T write(Database.SqlWork<T> work) {
        return db.inTransaction(
                c -> {
                    assert checkRep(c);
                    T result = work.run(c);
                    assert checkRep(c);
                    return result;
                });
    }

    private static void requireOne(int changed) {
        if (changed != 1) {
            throw new IllegalStateException("The lease is no longer held");
        }
    }

    private static String toJson(TelemetryRecord r) {
        ObjectNode node = JSON.createObjectNode();
        node.put("id", r.id());
        node.put("type", r.type().name());
        node.put("repo", r.repo());
        node.put("receivedAt", r.receivedAt().toString());
        ObjectNode attributes = node.putObject("attributes");
        r.attributes().forEach(attributes::put);
        return node.toString();
    }

    private static TelemetryRecord fromJson(String payload) {
        try {
            JsonNode n = JSON.readTree(payload);
            Map<String, String> attributes = new LinkedHashMap<>();
            n.path("attributes")
                    .properties()
                    .forEach(e -> attributes.put(e.getKey(), e.getValue().asText()));
            return new TelemetryRecord(
                    n.path("id").asText(),
                    EventType.valueOf(n.path("type").asText()),
                    n.path("repo").asText(),
                    attributes,
                    Instant.parse(n.path("receivedAt").asText()));
        } catch (JsonProcessingException e) {
            throw new ServiceException("Stored event is unreadable", e);
        }
    }

    private static boolean checkRep(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            assert one(
                            s,
                            "SELECT COUNT(*) FROM (SELECT repo FROM events WHERE status='leased'"
                                    + " GROUP BY repo HAVING COUNT(*)>1)")
                    == 0;
            assert one(
                            s,
                            "SELECT COUNT(*) FROM events WHERE status='leased'"
                                    + " AND (lease_owner IS NULL OR lease_until IS NULL)")
                    == 0;
            assert one(
                            s,
                            "SELECT COUNT(*) FROM events WHERE attempts<0 OR attempts>"
                                    + MAX_ATTEMPTS)
                    == 0;
        }
        return true;
    }

    private static int one(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
