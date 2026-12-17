package io.supplyguard.store;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.core.Checks;
import io.supplyguard.core.Severity;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The latest check of each repository's own code (FR-22).
 *
 * <p>Abstraction function: AF(table code_scans) = a map from repository name to its latest code
 * check: the commit checked, whether the check is running, done or failed, when it started and
 * ended, why it failed, and what it found.
 *
 * <p>Rep invariant: every repo passes {@link Checks#repository}; a running row has no finish time
 * and no error; a done row has a finish time and no error; a failed row has a finish time and an
 * error.
 *
 * <p>Safety from rep exposure: only immutable records are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class CodeScans {
    /** Where a code check stands. */
    public enum Status {
        /** Started and not finished. */
        RUNNING,
        /** Finished; its findings are stored. */
        DONE,
        /** Could not be done; the error says why. */
        FAILED
    }

    /**
     * One repository's latest code check.
     *
     * @param repo owner/name
     * @param head the commit checked
     * @param status where it stands
     * @param startedAt when it started
     * @param finishedAt when it ended, unless running
     * @param error why it failed, if it did
     * @param findings what it found, worst first; empty unless done
     */
    public record Scan(
            String repo,
            String head,
            Status status,
            Instant startedAt,
            Optional<Instant> finishedAt,
            Optional<String> error,
            List<CodeFinding> findings) {
        /**
         * Validates and copies.
         *
         * @param repo owner/name
         * @param head the commit checked
         * @param status where it stands
         * @param startedAt when it started
         * @param finishedAt when it ended
         * @param error why it failed
         * @param findings what it found
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures findings cannot be modified
         */
        public Scan {
            Checks.repository(repo);
            Objects.requireNonNull(head, "head");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(startedAt, "startedAt");
            Objects.requireNonNull(finishedAt, "finishedAt");
            Objects.requireNonNull(error, "error");
            findings = List.copyOf(findings);
        }
    }

    /** A check running longer than this is treated as lost, for example after a crash. */
    public static final Duration STALE = Duration.ofMinutes(30);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String COLUMNS = "repo,head,status,started_at,finished_at,error,findings";

    private final Database db;

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public CodeScans(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Marks a repository's code check as started, unless one is already running.
     *
     * @param repo owner/name
     * @param head the commit to check
     * @return true if the caller should run the check; false if one is already running
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if repo is not owner/name or head is blank
     * @requires true
     * @ensures on true, get(repo) is running for head and its earlier findings are gone; a check
     *     running longer than {@link #STALE} counts as lost and is replaced
     */
    public boolean start(String repo, String head) {
        Checks.repository(repo);
        Checks.text(head, "head");
        return db.inTransaction(
                c -> {
                    long now = db.now().toEpochMilli();
                    int n;
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO code_scans(repo,head,status,started_at)"
                                            + " VALUES(?,?,'running',?) ON CONFLICT(repo) DO UPDATE"
                                            + " SET head=excluded.head, status='running',"
                                            + " started_at=excluded.started_at, finished_at=NULL,"
                                            + " error=NULL, findings='[]'"
                                            + " WHERE code_scans.status<>'running'"
                                            + " OR code_scans.started_at<?")) {
                        ps.setString(1, repo);
                        ps.setString(2, head);
                        ps.setLong(3, now);
                        ps.setLong(4, now - STALE.toMillis());
                        n = ps.executeUpdate();
                    }
                    assert checkRep(c);
                    return n == 1;
                });
    }

    /**
     * Forgets checks that were running when SupplyGuard stopped, so they are done again.
     *
     * @return how many were forgotten
     * @requires no check is running, as when the service starts
     * @ensures no check is running; finished and failed checks are unchanged
     */
    public int forgetInterrupted() {
        return db.inTransaction(
                c -> {
                    int n;
                    try (PreparedStatement ps =
                            c.prepareStatement("DELETE FROM code_scans WHERE status='running'")) {
                        n = ps.executeUpdate();
                    }
                    assert checkRep(c);
                    return n;
                });
    }

    /**
     * Stores a finished check's findings.
     *
     * @param repo owner/name
     * @param findings what it found
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if repo is not owner/name
     * @requires start(repo, ...) returned true before
     * @ensures a running check of repo becomes done with findings; otherwise nothing changes
     */
    public void finish(String repo, List<CodeFinding> findings) {
        Checks.repository(repo);
        String json = write(List.copyOf(findings));
        end(repo, "done", null, json);
    }

    /**
     * Records that a check could not be done.
     *
     * @param repo owner/name
     * @param error why, for the user
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if repo is not owner/name or error is blank
     * @requires start(repo, ...) returned true before
     * @ensures a running check of repo becomes failed with error, shortened to 300 characters;
     *     otherwise nothing changes
     */
    public void fail(String repo, String error) {
        Checks.repository(repo);
        Checks.text(error, "error");
        end(repo, "failed", error.length() > 300 ? error.substring(0, 300) : error, "[]");
    }

    private void end(String repo, String status, String error, String findings) {
        db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE code_scans SET status=?, finished_at=?, error=?,"
                                            + " findings=? WHERE repo=? AND status='running'")) {
                        ps.setString(1, status);
                        ps.setLong(2, db.now().toEpochMilli());
                        ps.setString(3, error);
                        ps.setString(4, findings);
                        ps.setString(5, repo);
                        ps.executeUpdate();
                    }
                    assert checkRep(c);
                    return null;
                });
    }

    /**
     * Reads one repository's latest code check.
     *
     * @param repo owner/name
     * @return it, or empty if its code was never checked
     * @throws IllegalArgumentException if repo is not owner/name
     * @requires repo is not null
     * @ensures nothing is mutated
     */
    public Optional<Scan> get(String repo) {
        Checks.repository(repo);
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT " + COLUMNS + " FROM code_scans WHERE repo=?")) {
                        ps.setString(1, repo);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next() ? Optional.of(row(rs)) : Optional.empty();
                        }
                    }
                });
    }

    /**
     * Reads every repository's latest code check.
     *
     * @return them, by repository name
     * @requires true
     * @ensures nothing is mutated
     */
    public Map<String, Scan> all() {
        return db.locked(
                c -> {
                    Map<String, Scan> out = new LinkedHashMap<>();
                    try (PreparedStatement ps =
                                    c.prepareStatement(
                                            "SELECT "
                                                    + COLUMNS
                                                    + " FROM code_scans ORDER BY repo");
                            ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Scan s = row(rs);
                            out.put(s.repo(), s);
                        }
                    }
                    return Map.copyOf(out);
                });
    }

    private static Scan row(ResultSet rs) throws SQLException {
        long finished = rs.getLong(5);
        Optional<Instant> finishedAt =
                rs.wasNull() ? Optional.empty() : Optional.of(Instant.ofEpochMilli(finished));
        return new Scan(
                rs.getString(1),
                rs.getString(2),
                Status.valueOf(rs.getString(3).toUpperCase(Locale.ROOT)),
                Instant.ofEpochMilli(rs.getLong(4)),
                finishedAt,
                Optional.ofNullable(rs.getString(6)),
                read(rs.getString(7)));
    }

    private static String write(List<CodeFinding> findings) {
        ArrayNode a = JSON.createArrayNode();
        for (CodeFinding f : findings) {
            ObjectNode n = a.addObject();
            n.put("rule", f.rule());
            n.put("path", f.path());
            n.put("line", f.line());
            n.put("severity", f.severity().name());
            n.put("message", f.message());
            if (f.cwe().isPresent()) {
                n.put("cwe", f.cwe().get());
            }
        }
        return a.toString();
    }

    private static List<CodeFinding> read(String json) {
        JsonNode a;
        try {
            a = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            return List.of();
        }
        List<CodeFinding> out = new ArrayList<>();
        for (JsonNode n : a) {
            out.add(
                    new CodeFinding(
                            n.path("rule").asText(),
                            n.path("path").asText(),
                            n.path("line").asInt(),
                            Severity.valueOf(n.path("severity").asText()),
                            n.path("message").asText(),
                            n.has("cwe") ? Optional.of(n.path("cwe").asText()) : Optional.empty()));
        }
        return List.copyOf(out);
    }

    private static boolean checkRep(Connection c) throws SQLException {
        try (PreparedStatement ps =
                        c.prepareStatement(
                                "SELECT COUNT(*) FROM code_scans WHERE"
                                        + " (status='running' AND (finished_at IS NOT NULL"
                                        + " OR error IS NOT NULL))"
                                        + " OR (status='done' AND (finished_at IS NULL"
                                        + " OR error IS NOT NULL))"
                                        + " OR (status='failed' AND (finished_at IS NULL"
                                        + " OR error IS NULL))");
                ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getLong(1) == 0;
        }
    }
}
