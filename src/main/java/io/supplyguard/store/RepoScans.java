package io.supplyguard.store;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Outcome;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Read-only queries for the repositories view of the dashboard (FR-21): which event was each
 * repository's latest finished scan, what that scan decided, and how much work still waits.
 *
 * <p>A repository's current problems are the findings of its latest finished scan. Every scan
 * writes one audit row per finding and action, repeats included, so a finding that is gone from the
 * latest scan (its dependency was upgraded) is no longer current, and a scan with no audit rows
 * means no known problems.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class RepoScans {
    /**
     * One audit row of a scan.
     *
     * @param findingId the finding
     * @param inputJson the facts the policy saw
     * @param action the action
     * @param outcome how it ended
     * @param detail what happened, ending with the pull request or issue address if there is one
     */
    public record Decision(
            String findingId, String inputJson, ActionType action, Outcome outcome, String detail) {
        /**
         * Validates.
         *
         * @param findingId the finding
         * @param inputJson the facts the policy saw
         * @param action the action
         * @param outcome how it ended
         * @param detail what happened
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures the record is immutable
         */
        public Decision {
            Objects.requireNonNull(findingId, "findingId");
            Objects.requireNonNull(inputJson, "inputJson");
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /**
     * A finished scan.
     *
     * @param eventId the event id its audit rows carry
     * @param receivedAt when its event arrived
     */
    public record Scan(String eventId, Instant receivedAt) {
        /**
         * Validates.
         *
         * @param eventId the event id
         * @param receivedAt when its event arrived
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures the record is immutable
         */
        public Scan {
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(receivedAt, "receivedAt");
        }
    }

    private final Database db;

    /**
     * Creates the queries.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures nothing is mutated
     */
    public RepoScans(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Finds each repository's latest finished scan.
     *
     * @return the latest finished event, per repository that has one, by name
     * @requires true
     * @ensures nothing is mutated
     */
    public Map<String, Scan> latestScans() {
        return db.locked(
                c -> {
                    Map<String, Scan> out = new TreeMap<>();
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT e.repo, json_extract(e.payload,'$.id'),"
                                                    + " json_extract(e.payload,'$.receivedAt')"
                                                    + " FROM events e JOIN"
                                                    + " (SELECT repo, MAX(id) AS mid FROM events"
                                                    + " WHERE status='done' GROUP BY repo) m"
                                                    + " ON e.id=m.mid")) {
                        while (rs.next()) {
                            out.put(
                                    rs.getString(1),
                                    new Scan(rs.getString(2), Instant.parse(rs.getString(3))));
                        }
                    }
                    return Map.copyOf(out);
                });
    }

    /**
     * Counts the events still waiting or being worked on, per repository.
     *
     * @return the count per repository that has any
     * @requires true
     * @ensures nothing is mutated
     */
    public Map<String, Integer> waiting() {
        return db.locked(
                c -> {
                    Map<String, Integer> out = new HashMap<>();
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT repo, COUNT(*) FROM events"
                                                    + " WHERE status IN('queued','leased') GROUP BY repo")) {
                        while (rs.next()) {
                            out.put(rs.getString(1), rs.getInt(2));
                        }
                    }
                    return Map.copyOf(out);
                });
    }

    /**
     * Lists what one scan decided.
     *
     * @param eventId the scan's event id
     * @return its audit rows, oldest first
     * @throws NullPointerException if eventId is null
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Decision> decisions(String eventId) {
        Objects.requireNonNull(eventId, "eventId");
        return db.locked(
                c -> {
                    List<Decision> out = new ArrayList<>();
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT finding_id,input_json,action,outcome,detail FROM audit"
                                            + " WHERE event_id=? ORDER BY id")) {
                        ps.setString(1, eventId);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                out.add(
                                        new Decision(
                                                rs.getString(1),
                                                rs.getString(2),
                                                ActionType.valueOf(rs.getString(3)),
                                                Outcome.valueOf(rs.getString(4)),
                                                rs.getString(5)));
                            }
                        }
                    }
                    return List.copyOf(out);
                });
    }
}
