package io.supplyguard.store;

import io.supplyguard.core.Channel;
import io.supplyguard.core.Checks;
import io.supplyguard.core.Severity;
import io.supplyguard.notifier.Message;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Messages waiting to be delivered (NFR-5, T8.3, T8.4). A message is stored once per de-duplication
 * key and channel, so the same alert is never sent twice; delivery happens later and is retried, so
 * a chat outage never blocks the pipeline.
 *
 * <p>Abstraction function: AF(table outbox) = a set of messages, each pending (with a retry time
 * and attempt count) or sent.
 *
 * <p>Rep invariant: keys are unique; attempts &gt;= 0; a sent message has sent_at set.
 *
 * <p>Safety from rep exposure: only immutable records are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class Outbox {
    private final Database db;

    /**
     * A message waiting to be delivered.
     *
     * @param id sequence number
     * @param channel where it goes
     * @param message the message
     * @param attempts failed deliveries so far
     */
    public record Pending(long id, Channel channel, Message message, int attempts) {}

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public Outbox(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Stores a message unless the same key was stored for the channel before.
     *
     * @param channel where it goes
     * @param message the message
     * @return true if it was stored, false if it repeated an earlier one
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures exactly one row exists for the key and channel; committed before return
     */
    public boolean add(Channel channel, Message message) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(message, "message");
        return db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT OR IGNORE INTO outbox(dedup_key,channel,severity,subject,body,next_try_at)"
                                            + " VALUES(?,?,?,?,?,?)")) {
                        ps.setString(1, channel + "|" + message.dedupKey());
                        ps.setString(2, channel.name());
                        ps.setString(3, message.severity().name());
                        ps.setString(4, message.subject());
                        ps.setString(5, message.body());
                        ps.setLong(6, db.now().toEpochMilli());
                        return ps.executeUpdate() == 1;
                    }
                });
    }

    /**
     * Lists pending messages of some channels whose retry time has come, oldest first. Messages of
     * other channels do not count towards the limit, so they cannot hold these back.
     *
     * @param channels the channels that can deliver now
     * @param limit most messages
     * @return the messages, none if channels is empty
     * @throws NullPointerException if channels is null
     * @throws IllegalArgumentException if limit is below 1
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Pending> due(Set<Channel> channels, int limit) {
        List<Channel> wanted = List.copyOf(channels);
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1");
        }
        String marks = String.join(",", Collections.nCopies(wanted.size(), "?"));
        long now = db.now().toEpochMilli();
        return db.locked(
                c -> {
                    List<Pending> out = new ArrayList<>();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT id,dedup_key,channel,severity,subject,body,attempts FROM outbox"
                                            + " WHERE sent_at IS NULL AND next_try_at<=?"
                                            + " AND channel IN("
                                            + marks
                                            + ") ORDER BY id LIMIT ?")) {
                        int i = 1;
                        ps.setLong(i++, now);
                        for (Channel ch : wanted) {
                            ps.setString(i++, ch.name());
                        }
                        ps.setInt(i, limit);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                Channel ch = Channel.valueOf(rs.getString("channel"));
                                String key =
                                        rs.getString("dedup_key").substring(ch.name().length() + 1);
                                out.add(
                                        new Pending(
                                                rs.getLong("id"),
                                                ch,
                                                new Message(
                                                        key,
                                                        Severity.valueOf(rs.getString("severity")),
                                                        rs.getString("subject"),
                                                        rs.getString("body")),
                                                rs.getInt("attempts")));
                            }
                        }
                    }
                    return List.copyOf(out);
                });
    }

    /**
     * Marks a message delivered.
     *
     * @param id its sequence number
     * @requires id came from due
     * @ensures the message is never due again
     */
    public void sent(long id) {
        long now = db.now().toEpochMilli();
        update("UPDATE outbox SET sent_at=?, last_error=NULL WHERE id=?", now, id, null);
    }

    /**
     * Records a failed delivery.
     *
     * @param id its sequence number
     * @param error what failed, without secrets
     * @param nextTry when to try again
     * @throws NullPointerException if an object argument is null
     * @requires id came from due
     * @ensures attempts rose by one and the message is not due before nextTry
     */
    public void failed(long id, String error, Instant nextTry) {
        Checks.text(error, "error");
        update(
                "UPDATE outbox SET attempts=attempts+1, next_try_at=?, last_error=? WHERE id=?",
                nextTry.toEpochMilli(),
                id,
                error);
    }

    /**
     * Counts undelivered messages.
     *
     * @return pending messages, due or not
     * @requires true
     * @ensures nothing is mutated
     */
    public long pendingCount() {
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                                    c.prepareStatement(
                                            "SELECT COUNT(*) FROM outbox WHERE sent_at IS NULL");
                            ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? rs.getLong(1) : 0L;
                    }
                });
    }

    /**
     * Delivery state of the whole outbox, for the dashboard.
     *
     * @param sent messages delivered
     * @param pending messages not yet delivered, due or not
     * @param retrying pending messages that failed at least once
     */
    public record Counts(long sent, long pending, long retrying) {}

    /**
     * Counts messages by delivery state.
     *
     * @return the counts, read in one query
     * @requires true
     * @ensures nothing is mutated; retrying is at most pending
     */
    public Counts counts() {
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                                    c.prepareStatement(
                                            "SELECT COALESCE(SUM(sent_at IS NOT NULL),0),"
                                                    + " COALESCE(SUM(sent_at IS NULL),0),"
                                                    + " COALESCE(SUM(sent_at IS NULL AND attempts>0),0)"
                                                    + " FROM outbox");
                            ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        return new Counts(rs.getLong(1), rs.getLong(2), rs.getLong(3));
                    }
                });
    }

    private void update(String sql, long first, long id, String text) {
        db.inTransaction(
                c -> {
                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        ps.setLong(1, first);
                        if (text == null) {
                            ps.setLong(2, id);
                        } else {
                            ps.setString(2, text);
                            ps.setLong(3, id);
                        }
                        ps.executeUpdate();
                    }
                    return null;
                });
    }
}
