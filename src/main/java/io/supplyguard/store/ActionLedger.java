package io.supplyguard.store;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Checks;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The record of actions already taken, so that nothing is done twice (FR-22).
 *
 * <p>Abstraction function: AF(table actions) = the map from action key to its state, STARTED (the
 * action may have happened) or DONE, plus the address of what it created.
 *
 * <p>Rep invariant: keys are unique and not blank; a STARTED action has no address; a state is
 * STARTED or DONE.
 *
 * <p>Safety from rep exposure: the representation is rows in the database; only values and
 * immutable lists are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held, with checkRep
 * inside it, at the start and at the end.
 *
 * <p>Use: call {@link #tryRecord} before the outside call and {@link #markDone} after it. After a
 * crash, {@link #unfinished} lists actions to look for on GitHub by their hidden marker.
 */
public final class ActionLedger {
    /** State of a recorded action. */
    public enum State {
        /** Recorded before the outside call; it may or may not have happened. */
        STARTED,
        /** Finished. */
        DONE
    }

    private final Database db;

    /**
     * Creates a ledger over a database.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the ledger shares db's lock with the other stores
     */
    public ActionLedger(Database db) {
        this.db = Objects.requireNonNull(db, "db");
        db.locked(c -> checkRep(c));
    }

    /**
     * Records that an action is about to be taken.
     *
     * @param key the action key, see {@code Command#actionKey}
     * @param type the kind of action
     * @return true if the key is new and the caller should act, false if it was recorded before
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if key is blank
     * @requires true
     * @ensures the key is in the ledger exactly once, committed before return
     */
    public boolean tryRecord(String key, ActionType type) {
        Checks.text(key, "key");
        Objects.requireNonNull(type, "type");
        return write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT OR IGNORE INTO actions(action_key,type,state)"
                                            + " VALUES(?,?,'started')")) {
                        ps.setString(1, key);
                        ps.setString(2, type.name());
                        return ps.executeUpdate() == 1;
                    }
                });
    }

    /**
     * Records that an action finished.
     *
     * @param key a key recorded earlier
     * @param url address of what was created, if anything
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if the key is unknown or url does not start with https://
     * @requires true
     * @ensures the action is DONE
     */
    public void markDone(String key, Optional<String> url) {
        Checks.text(key, "key");
        if (Objects.requireNonNull(url, "url").isPresent() && !url.get().startsWith("https://")) {
            throw new IllegalArgumentException("url must use HTTPS");
        }
        write(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE actions SET state='done', external_url=? WHERE action_key=?")) {
                        ps.setString(1, url.orElse(null));
                        ps.setString(2, key);
                        if (ps.executeUpdate() != 1) {
                            throw new IllegalArgumentException("Unknown action key: " + key);
                        }
                    }
                    return null;
                });
    }

    /**
     * Looks up the state of an action.
     *
     * @param key the action key
     * @return its state, or empty if it was never recorded
     * @throws NullPointerException if key is null
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<State> state(String key) {
        Objects.requireNonNull(key, "key");
        return read(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement("SELECT state FROM actions WHERE action_key=?")) {
                        ps.setString(1, key);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next()
                                    ? Optional.of(
                                            State.valueOf(rs.getString(1).toUpperCase(Locale.ROOT)))
                                    : Optional.<State>empty();
                        }
                    }
                });
    }

    /**
     * Looks up what an action created.
     *
     * @param key the action key
     * @return the address, or empty if none was recorded
     * @throws NullPointerException if key is null
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<String> url(String key) {
        Objects.requireNonNull(key, "key");
        return read(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT external_url FROM actions WHERE action_key=?")) {
                        ps.setString(1, key);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next()
                                    ? Optional.ofNullable(rs.getString(1))
                                    : Optional.<String>empty();
                        }
                    }
                });
    }

    /**
     * Lists actions that were started but not finished, for crash recovery.
     *
     * @return their keys in the order recorded, as an unmodifiable list
     * @requires true
     * @ensures nothing is mutated
     */
    public List<String> unfinished() {
        return read(
                c -> {
                    List<String> keys = new ArrayList<>();
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT action_key FROM actions WHERE state='started'"
                                                    + " ORDER BY rowid")) {
                        while (rs.next()) {
                            keys.add(rs.getString(1));
                        }
                    }
                    return List.copyOf(keys);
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

    private <T> T read(Database.SqlWork<T> work) {
        return db.locked(
                c -> {
                    assert checkRep(c);
                    T result = work.run(c);
                    assert checkRep(c);
                    return result;
                });
    }

    private static boolean checkRep(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            assert count(s, "SELECT COUNT(*) FROM actions WHERE TRIM(action_key)=''") == 0;
            assert count(
                            s,
                            "SELECT COUNT(*) FROM actions"
                                    + " WHERE state='started' AND external_url IS NOT NULL")
                    == 0;
        }
        return true;
    }

    private static int count(Statement s, String sql) throws SQLException {
        try (ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
