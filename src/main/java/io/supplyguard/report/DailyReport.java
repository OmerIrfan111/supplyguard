package io.supplyguard.report;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Outcome;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One day's summary of the audit log (FR-18, UC-4). Every number is counted from the audit rows of
 * that local date, so the report always agrees with the database (T8.6). Immutable.
 */
public final class DailyReport {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern PR_URL =
            Pattern.compile("https://github\\.com/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/pull/\\d{1,9}");

    private final LocalDate date;
    private final ZoneId zone;
    private final long rows;
    private final Map<ActionType, Map<Outcome, Long>> actions;
    private final Map<String, Long> bySeverity;
    private final int findings;
    private final List<String> pullRequests;

    private DailyReport(
            LocalDate date,
            ZoneId zone,
            long rows,
            Map<ActionType, Map<Outcome, Long>> actions,
            Map<String, Long> bySeverity,
            int findings,
            List<String> pullRequests) {
        this.date = date;
        this.zone = zone;
        this.rows = rows;
        this.actions = actions;
        this.bySeverity = bySeverity;
        this.findings = findings;
        this.pullRequests = pullRequests;
    }

    /**
     * Builds the report for a date.
     *
     * @param db the database
     * @param date the local date
     * @param zone the zone that defines the date's start and end
     * @return the report
     * @throws NullPointerException if an argument is null
     * @requires db is open
     * @ensures rows() equals the number of audit rows written during the date
     */
    public static DailyReport build(Database db, LocalDate date, ZoneId zone) {
        Objects.requireNonNull(date, "date");
        List<AuditRecord> day =
                new AuditStore(db)
                        .between(
                                date.atStartOfDay(zone).toInstant(),
                                date.plusDays(1).atStartOfDay(zone).toInstant());
        Map<ActionType, Map<Outcome, Long>> actions = new EnumMap<>(ActionType.class);
        Map<String, String> severityOf = new TreeMap<>();
        Set<String> prs = new LinkedHashSet<>();
        for (AuditRecord r : day) {
            actions.computeIfAbsent(r.action(), a -> new EnumMap<>(Outcome.class))
                    .merge(r.outcome(), 1L, Long::sum);
            severityOf.putIfAbsent(r.findingId(), severity(r.inputJson()));
            if (r.action() == ActionType.OPEN_FIX_PR && r.outcome() == Outcome.SUCCEEDED) {
                Matcher m = PR_URL.matcher(r.detail());
                if (m.find()) {
                    prs.add(m.group());
                }
            }
        }
        Map<String, Long> bySeverity = new TreeMap<>();
        severityOf.values().forEach(s -> bySeverity.merge(s, 1L, Long::sum));
        Map<ActionType, Map<Outcome, Long>> frozen = new EnumMap<>(ActionType.class);
        actions.forEach((k, v) -> frozen.put(k, Map.copyOf(v)));
        return new DailyReport(
                date,
                zone,
                day.size(),
                Map.copyOf(frozen),
                Map.copyOf(bySeverity),
                new HashSet<>(severityOf.keySet()).size(),
                List.copyOf(prs));
    }

    private static String severity(String json) {
        try {
            return JSON.readTree(json).path("severity").asText("UNKNOWN");
        } catch (JsonProcessingException e) {
            return "UNKNOWN";
        }
    }

    /**
     * Gives the date.
     *
     * @return the report date
     * @requires true
     * @ensures nothing is mutated
     */
    public LocalDate date() {
        return date;
    }

    /**
     * Counts audit rows.
     *
     * @return rows written during the date
     * @requires true
     * @ensures the result equals the sum of actions()
     */
    public long rows() {
        return rows;
    }

    /**
     * Counts rows by action and outcome.
     *
     * @return counts; absent pairs did not occur
     * @requires true
     * @ensures the result cannot be modified
     */
    public Map<ActionType, Map<Outcome, Long>> actions() {
        return Map.copyOf(actions);
    }

    /**
     * Counts distinct findings by severity.
     *
     * @return counts by severity name
     * @requires true
     * @ensures the result cannot be modified
     */
    public Map<String, Long> findingsBySeverity() {
        return Map.copyOf(bySeverity);
    }

    /**
     * Counts distinct findings acted on.
     *
     * @return the number of distinct finding ids
     * @requires true
     * @ensures the result equals the sum of findingsBySeverity()
     */
    public int findings() {
        return findings;
    }

    /**
     * Lists the pull requests opened.
     *
     * @return their addresses, in order
     * @requires true
     * @ensures the result cannot be modified
     */
    public List<String> pullRequests() {
        return List.copyOf(pullRequests);
    }

    /**
     * Writes the report as Markdown.
     *
     * @return the full report; it holds only counts, severities and pull request links
     * @requires true
     * @ensures no free-text audit detail appears, so no secret or untrusted text can leak
     */
    public String markdown() {
        StringBuilder sb = new StringBuilder();
        sb.append("# SupplyGuard daily report: ")
                .append(date)
                .append(" (")
                .append(zone)
                .append(")\n\n");
        sb.append(summary()).append("\n\n");
        sb.append("## Actions\n\n| Action | Outcome | Count |\n| --- | --- | --- |\n");
        actions.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(
                        a ->
                                new TreeMap<>(a.getValue())
                                        .forEach(
                                                (o, n) ->
                                                        sb.append("| ")
                                                                .append(a.getKey())
                                                                .append(" | ")
                                                                .append(o)
                                                                .append(" | ")
                                                                .append(n)
                                                                .append(" |\n")));
        sb.append("\n## Findings by severity\n\n");
        bySeverity.forEach((s, n) -> sb.append("- ").append(s).append(": ").append(n).append('\n'));
        sb.append("\n## Pull requests opened\n\n");
        if (pullRequests.isEmpty()) {
            sb.append("None.\n");
        }
        pullRequests.forEach(u -> sb.append("- ").append(u).append('\n'));
        return sb.toString();
    }

    /**
     * Gives a one-line summary for chat.
     *
     * @return counts of rows, findings, pull requests, blocked and failed actions
     * @requires true
     * @ensures nothing is mutated
     */
    public String summary() {
        long blocked = count(Outcome.BLOCKED);
        long failed = count(Outcome.FAILED);
        return rows
                + " actions on "
                + findings
                + " findings; "
                + pullRequests.size()
                + " pull requests opened, "
                + blocked
                + " blocked, "
                + failed
                + " failed.";
    }

    private long count(Outcome o) {
        List<Long> n = new ArrayList<>();
        actions.values().forEach(m -> n.add(m.getOrDefault(o, 0L)));
        return n.stream().mapToLong(Long::longValue).sum();
    }
}
