package io.supplyguard.store;

import io.supplyguard.core.Checks;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The list of finished checks shown on the History page: each check of a repository's libraries or
 * its own code, when it ended, and what it found. Rows are only appended, never changed.
 *
 * <p>Abstraction function: AF(table check_log) = the sequence of finished checks, oldest first.
 *
 * <p>Rep invariant: kind is library or code; problems is not negative; a failed check found no
 * problems (enforced by {@link #record}).
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class CheckLog {
    /** What was checked. */
    public enum Kind {
        /** The libraries a repository uses. */
        LIBRARY,
        /** The repository's own code. */
        CODE
    }

    /**
     * One finished check.
     *
     * @param id its position in the log
     * @param time when it ended
     * @param repo owner/name
     * @param kind what was checked
     * @param commit the commit checked, if known
     * @param ok whether the check could be done
     * @param problems how many problems it found
     * @param detail what happened, for the user
     */
    public record Entry(
            long id,
            Instant time,
            String repo,
            Kind kind,
            Optional<String> commit,
            boolean ok,
            int problems,
            String detail) {
        /**
         * Validates.
         *
         * @param id its position
         * @param time when it ended
         * @param repo owner/name
         * @param kind what was checked
         * @param commit the commit checked
         * @param ok whether it could be done
         * @param problems how many problems it found
         * @param detail what happened
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures the record is immutable
         */
        public Entry {
            Objects.requireNonNull(time, "time");
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(commit, "commit");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /** The most entries one call returns. */
    public static final int MAX_LIMIT = 200;

    private final Database db;

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public CheckLog(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Appends a finished check.
     *
     * @param repo owner/name
     * @param kind what was checked
     * @param commit the commit checked, if known
     * @param ok whether the check could be done
     * @param problems how many problems it found
     * @param detail what happened, for the user; shortened to 300 characters
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if repo is not owner/name, problems is negative, or a failed
     *     check reports problems
     * @requires true
     * @ensures one row is appended with the current time
     */
    public void record(
            String repo,
            Kind kind,
            Optional<String> commit,
            boolean ok,
            int problems,
            String detail) {
        Checks.repository(repo);
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(commit, "commit");
        Objects.requireNonNull(detail, "detail");
        if (problems < 0 || (!ok && problems > 0)) {
            throw new IllegalArgumentException("Invalid problem count");
        }
        String d = detail.length() > 300 ? detail.substring(0, 300) : detail;
        db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO check_log(time,repo,kind,commit_id,ok,problems,"
                                            + "detail) VALUES(?,?,?,?,?,?,?)")) {
                        ps.setLong(1, db.now().toEpochMilli());
                        ps.setString(2, repo);
                        ps.setString(3, kind.name().toLowerCase(Locale.ROOT));
                        ps.setString(4, commit.orElse(null));
                        ps.setInt(5, ok ? 1 : 0);
                        ps.setInt(6, problems);
                        ps.setString(7, d);
                        ps.executeUpdate();
                    }
                    return null;
                });
    }

    /**
     * Counts the problems the rules decided on for one event: one per distinct finding.
     *
     * @param eventId the event's id
     * @return how many findings the audit log holds for it
     * @throws NullPointerException if eventId is null
     * @requires true
     * @ensures nothing is mutated
     */
    public int problemsDecidedFor(String eventId) {
        Objects.requireNonNull(eventId, "eventId");
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT COUNT(DISTINCT finding_id) FROM audit WHERE event_id=?")) {
                        ps.setString(1, eventId);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next() ? rs.getInt(1) : 0;
                        }
                    }
                });
    }

    /**
     * Lists the latest checks, newest first.
     *
     * @param limit the most to return, from 1 to {@link #MAX_LIMIT}
     * @param repo only this repository's checks, if given
     * @return the entries
     * @throws IllegalArgumentException if limit is out of range
     * @requires repo is not null
     * @ensures nothing is mutated
     */
    public List<Entry> recent(int limit, Optional<String> repo) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be 1 to " + MAX_LIMIT);
        }
        Objects.requireNonNull(repo, "repo");
        return db.locked(
                c -> {
                    List<Entry> out = new ArrayList<>();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT id,time,repo,kind,commit_id,ok,problems,detail"
                                            + " FROM check_log WHERE (? IS NULL OR repo=?)"
                                            + " ORDER BY id DESC LIMIT ?")) {
                        ps.setString(1, repo.orElse(null));
                        ps.setString(2, repo.orElse(null));
                        ps.setInt(3, limit);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                out.add(
                                        new Entry(
                                                rs.getLong(1),
                                                Instant.ofEpochMilli(rs.getLong(2)),
                                                rs.getString(3),
                                                Kind.valueOf(
                                                        rs.getString(4).toUpperCase(Locale.ROOT)),
                                                Optional.ofNullable(rs.getString(5)),
                                                rs.getInt(6) == 1,
                                                rs.getInt(7),
                                                rs.getString(8)));
                            }
                        }
                    }
                    return List.copyOf(out);
                });
    }
}
