package io.supplyguard.store;

import io.supplyguard.core.Checks;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * The history of activated policies, so the last valid policy survives a restart (DSL-4, UC-5).
 *
 * <p>Abstraction function: AF(table policy_versions) = the sequence of policies activated so far,
 * oldest first; the active policy is the last one.
 *
 * <p>Rep invariant: every row has a non-blank hash and text.
 *
 * <p>Safety from rep exposure: only immutable records are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class PolicyVersions {
    private final Database db;

    /**
     * One activated policy.
     *
     * @param seq its position in the history, larger for later ones
     * @param hash SHA-256 of text
     * @param text the policy text
     * @param activatedAt when it became active
     */
    public record Stored(long seq, String hash, String text, Instant activatedAt) {
        /**
         * Validates.
         *
         * @param seq its position in the history
         * @param hash SHA-256 of text
         * @param text the policy text
         * @param activatedAt when it became active
         * @throws NullPointerException if an object argument is null
         * @throws IllegalArgumentException if hash or text is blank
         * @requires true
         * @ensures hash() and text() are not blank
         */
        public Stored {
            Checks.text(hash, "hash");
            Checks.text(text, "text");
            Objects.requireNonNull(activatedAt, "activatedAt");
        }
    }

    /**
     * Creates the store over a database.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public PolicyVersions(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Records a newly activated policy.
     *
     * @param hash SHA-256 of text
     * @param text a policy that passed validation
     * @return the new entry
     * @throws IllegalArgumentException if hash or text is blank
     * @requires text is a valid policy and hash is its SHA-256
     * @ensures latest() returns the new entry; it is committed before return
     */
    public Stored activate(String hash, String text) {
        Checks.text(hash, "hash");
        Checks.text(text, "text");
        return db.inTransaction(
                c -> {
                    Instant now = db.now();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO policy_versions(hash,text,activated_at) VALUES(?,?,?)")) {
                        ps.setString(1, hash);
                        ps.setString(2, text);
                        ps.setLong(3, now.toEpochMilli());
                        ps.executeUpdate();
                    }
                    try (Statement s = c.createStatement();
                            ResultSet rs = s.executeQuery("SELECT last_insert_rowid()")) {
                        rs.next();
                        return new Stored(rs.getLong(1), hash, text, now);
                    }
                });
    }

    /**
     * Reads the active policy.
     *
     * @return the most recently activated entry, or empty if none was ever activated
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<Stored> latest() {
        return db.locked(
                c -> {
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT seq,hash,text,activated_at FROM policy_versions"
                                                    + " ORDER BY seq DESC LIMIT 1")) {
                        if (!rs.next()) {
                            return Optional.empty();
                        }
                        return Optional.of(
                                new Stored(
                                        rs.getLong(1),
                                        rs.getString(2),
                                        rs.getString(3),
                                        Instant.ofEpochMilli(rs.getLong(4))));
                    }
                });
    }
}
