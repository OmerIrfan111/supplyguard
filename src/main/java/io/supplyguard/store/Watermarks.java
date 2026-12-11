package io.supplyguard.store;

import io.supplyguard.core.Checks;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Remembers, per advisory feed, the latest update already delivered, so a restart resumes where it
 * stopped (FR-6, NFR-5).
 *
 * <p>Abstraction function: AF(table feed_watermarks) = a map from feed name to the latest delivered
 * update time.
 *
 * <p>Rep invariant: feed names are not blank; a watermark only moves forward.
 *
 * <p>Safety from rep exposure: only immutable values are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class Watermarks {
    private final Database db;

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public Watermarks(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Reads a feed's watermark.
     *
     * @param feed feed name
     * @return the latest delivered update, if any
     * @throws IllegalArgumentException if feed is blank
     * @requires feed is not null
     * @ensures nothing is mutated
     */
    public Optional<Instant> get(String feed) {
        Checks.text(feed, "feed");
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT updated_at FROM feed_watermarks WHERE feed=?")) {
                        ps.setString(1, feed);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next()
                                    ? Optional.of(Instant.ofEpochMilli(rs.getLong(1)))
                                    : Optional.empty();
                        }
                    }
                });
    }

    /**
     * Moves a feed's watermark forward.
     *
     * @param feed feed name
     * @param updated the latest delivered update
     * @throws IllegalArgumentException if feed is blank
     * @requires no argument is null
     * @ensures get(feed) is the later of its old value and updated; committed before return
     */
    public void advance(String feed, Instant updated) {
        Checks.text(feed, "feed");
        Objects.requireNonNull(updated, "updated");
        db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO feed_watermarks(feed,updated_at) VALUES(?,?)"
                                            + " ON CONFLICT(feed) DO UPDATE SET updated_at=MAX(updated_at, excluded.updated_at)")) {
                        ps.setString(1, feed);
                        ps.setLong(2, updated.toEpochMilli());
                        ps.executeUpdate();
                    }
                    return null;
                });
    }
}
