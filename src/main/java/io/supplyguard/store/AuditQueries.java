package io.supplyguard.store;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.Outcome;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only summaries of the audit table for the dashboard. It never writes, so it cannot weaken
 * the append-only guarantee of {@link AuditStore}.
 *
 * <p>Thread safety: every method runs with the {@link Database} lock held; results are immutable.
 */
public final class AuditQueries {
    /** The most rows {@link #recent} returns. */
    public static final int MAX_LIMIT = 1000;

    private final Database db;

    /**
     * The latest known state of one finding.
     *
     * @param repo repository
     * @param findingId the finding
     * @param inputJson the facts recorded with its latest decision
     * @param lastTime when it was last audited
     * @param lastAction the latest audited action
     * @param lastOutcome what happened to it
     * @param done every action that succeeded for it so far
     */
    public record FindingStatus(
            String repo,
            String findingId,
            String inputJson,
            Instant lastTime,
            ActionType lastAction,
            Outcome lastOutcome,
            Set<ActionType> done) {
        /**
         * Copies the set.
         *
         * @param repo repository
         * @param findingId the finding
         * @param inputJson recorded facts
         * @param lastTime last audit time
         * @param lastAction latest action
         * @param lastOutcome its outcome
         * @param done succeeded actions
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures done() is an unmodifiable copy
         */
        public FindingStatus {
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(findingId, "findingId");
            Objects.requireNonNull(inputJson, "inputJson");
            Objects.requireNonNull(lastTime, "lastTime");
            Objects.requireNonNull(lastAction, "lastAction");
            Objects.requireNonNull(lastOutcome, "lastOutcome");
            done = Set.copyOf(done);
        }
    }

    /**
     * One audit row with its sequence number.
     *
     * @param id sequence number, larger for later rows
     * @param time when it was written
     * @param eventId the event behind it
     * @param repo repository
     * @param findingId the finding
     * @param policyHash the policy that decided
     * @param ruleLines the matching rule lines
     * @param action the action
     * @param outcome what happened
     * @param detail extra text, such as a link
     */
    public record Row(
            long id,
            Instant time,
            String eventId,
            String repo,
            String findingId,
            String policyHash,
            List<Integer> ruleLines,
            ActionType action,
            Outcome outcome,
            String detail) {
        /**
         * Copies the list.
         *
         * @param id sequence number
         * @param time when written
         * @param eventId event
         * @param repo repository
         * @param findingId finding
         * @param policyHash policy
         * @param ruleLines rule lines
         * @param action action
         * @param outcome outcome
         * @param detail extra text
         * @throws NullPointerException if an object argument is null
         * @requires true
         * @ensures ruleLines() is an unmodifiable copy
         */
        public Row {
            Objects.requireNonNull(time, "time");
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(findingId, "findingId");
            Objects.requireNonNull(policyHash, "policyHash");
            ruleLines = List.copyOf(ruleLines);
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /**
     * Creates the queries over a database.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures nothing is read yet
     */
    public AuditQueries(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Counts audit rows by action and outcome.
     *
     * @return a count for every action and outcome pair, zero included, as unmodifiable maps
     * @requires true
     * @ensures nothing is mutated
     */
    public Map<ActionType, Map<Outcome, Long>> actionCounts() {
        return db.locked(
                c -> {
                    Map<ActionType, Map<Outcome, Long>> counts = new EnumMap<>(ActionType.class);
                    for (ActionType a : ActionType.values()) {
                        Map<Outcome, Long> row = new EnumMap<>(Outcome.class);
                        for (Outcome o : Outcome.values()) {
                            row.put(o, 0L);
                        }
                        counts.put(a, row);
                    }
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT action,outcome,COUNT(*) FROM audit GROUP BY action,outcome")) {
                        while (rs.next()) {
                            counts.get(ActionType.valueOf(rs.getString(1)))
                                    .put(Outcome.valueOf(rs.getString(2)), rs.getLong(3));
                        }
                    }
                    Map<ActionType, Map<Outcome, Long>> frozen = new EnumMap<>(ActionType.class);
                    counts.forEach((k, v) -> frozen.put(k, Map.copyOf(v)));
                    return Map.copyOf(frozen);
                });
    }

    /**
     * Counts decisions: distinct pairs of event and finding.
     *
     * @return how many decisions were audited
     * @requires true
     * @ensures nothing is mutated
     */
    public long decisions() {
        return db.locked(
                c -> {
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT COUNT(*) FROM (SELECT DISTINCT event_id,finding_id FROM audit)")) {
                        rs.next();
                        return rs.getLong(1);
                    }
                });
    }

    /**
     * Gives the latest state of every audited finding.
     *
     * @return one entry per finding, ordered by repository then finding id
     * @requires true
     * @ensures nothing is mutated
     */
    public List<FindingStatus> findings() {
        return db.locked(
                c -> {
                    List<FindingStatus> out = new ArrayList<>();
                    try (Statement s = c.createStatement();
                            ResultSet rs =
                                    s.executeQuery(
                                            "SELECT a.repo,a.finding_id,a.input_json,a.time,a.action,a.outcome,g.done"
                                                    + " FROM audit a JOIN (SELECT finding_id, MAX(id) AS mid,"
                                                    + " group_concat(DISTINCT CASE WHEN outcome='SUCCEEDED'"
                                                    + " THEN action END) AS done FROM audit GROUP BY finding_id) g"
                                                    + " ON a.id=g.mid ORDER BY a.repo, a.finding_id")) {
                        while (rs.next()) {
                            String done = rs.getString(7);
                            Set<ActionType> types = EnumSet.noneOf(ActionType.class);
                            if (done != null && !done.isEmpty()) {
                                Arrays.stream(done.split(","))
                                        .map(ActionType::valueOf)
                                        .forEach(types::add);
                            }
                            out.add(
                                    new FindingStatus(
                                            rs.getString(1),
                                            rs.getString(2),
                                            rs.getString(3),
                                            Instant.ofEpochMilli(rs.getLong(4)),
                                            ActionType.valueOf(rs.getString(5)),
                                            Outcome.valueOf(rs.getString(6)),
                                            types));
                        }
                    }
                    return List.copyOf(out);
                });
    }

    /**
     * Lists the latest audit rows.
     *
     * @param limit the most rows, from 1 to {@value #MAX_LIMIT}
     * @param repo only rows of this repository, if present
     * @param includeDuplicates whether DUPLICATE rows are included
     * @return rows, newest first
     * @throws IllegalArgumentException if limit is out of range
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Row> recent(int limit, Optional<String> repo, boolean includeDuplicates) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be from 1 to " + MAX_LIMIT);
        }
        String sql =
                "SELECT id,time,event_id,repo,finding_id,policy_hash,rule_lines,action,outcome,detail"
                        + " FROM audit WHERE (? IS NULL OR repo=?)"
                        + (includeDuplicates ? "" : " AND outcome<>'DUPLICATE'")
                        + " ORDER BY id DESC LIMIT ?";
        return db.locked(
                c -> {
                    List<Row> out = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        ps.setString(1, repo.orElse(null));
                        ps.setString(2, repo.orElse(null));
                        ps.setInt(3, limit);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                String lines = rs.getString(7);
                                out.add(
                                        new Row(
                                                rs.getLong(1),
                                                Instant.ofEpochMilli(rs.getLong(2)),
                                                rs.getString(3),
                                                rs.getString(4),
                                                rs.getString(5),
                                                rs.getString(6),
                                                lines.isEmpty()
                                                        ? List.of()
                                                        : Arrays.stream(lines.split(","))
                                                                .map(Integer::valueOf)
                                                                .toList(),
                                                ActionType.valueOf(rs.getString(8)),
                                                Outcome.valueOf(rs.getString(9)),
                                                rs.getString(10)));
                            }
                        }
                    }
                    return List.copyOf(out);
                });
    }

    /**
     * Counts rows with one outcome.
     *
     * @param repo only rows of this repository, if present
     * @param outcome the outcome
     * @return how many rows
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is mutated
     */
    public long count(Optional<String> repo, Outcome outcome) {
        Objects.requireNonNull(outcome, "outcome");
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT COUNT(*) FROM audit WHERE (? IS NULL OR repo=?) AND outcome=?")) {
                        ps.setString(1, repo.orElse(null));
                        ps.setString(2, repo.orElse(null));
                        ps.setString(3, outcome.name());
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            return rs.getLong(1);
                        }
                    }
                });
    }
}
