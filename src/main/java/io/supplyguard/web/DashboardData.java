package io.supplyguard.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Checks;
import io.supplyguard.core.Outcome;
import io.supplyguard.policy.PolicyCompiler;
import io.supplyguard.store.AuditQueries;
import io.supplyguard.store.CheckLog;
import io.supplyguard.store.CodeScans;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.Outbox;
import io.supplyguard.store.PolicyVersions;
import io.supplyguard.store.RepoScans;
import io.supplyguard.store.Reports;
import io.supplyguard.store.WatchedRepos;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builds the dashboard's JSON documents from the database. Stateless apart from its stores. */
final class DashboardData {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int DEFAULT_LIMIT = 100;
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{7,40}");
    private static final Pattern GITHUB_URL =
            Pattern.compile("https://github\\.com/[A-Za-z0-9._/-]+$");

    private final EventQueue queue;
    private final AuditQueries audit;
    private final PolicyVersions policies;
    private final Outbox outbox;
    private final Reports reports;
    private final WatchedRepos watched;
    private final RepoScans scans;
    private final CodeScans code;
    private final CheckLog checkLog;

    DashboardData(Database db) {
        this.queue = new EventQueue(db);
        this.audit = new AuditQueries(db);
        this.policies = new PolicyVersions(db);
        this.outbox = new Outbox(db);
        this.reports = new Reports(db);
        this.watched = new WatchedRepos(db);
        this.scans = new RepoScans(db);
        this.code = new CodeScans(db);
        this.checkLog = new CheckLog(db);
    }

    /**
     * Every repository the agent watches or has scanned, with the problems its latest finished scan
     * found and the pull requests and issues opened for them (FR-21).
     */
    ObjectNode repos(boolean canConnect, Optional<java.util.List<String>> alertChannels) {
        ObjectNode root = JSON.createObjectNode();
        root.put("canConnect", canConnect);
        if (alertChannels.isPresent()) {
            ArrayNode channels = root.putArray("alertChannels");
            alertChannels.get().forEach(channels::add);
        } else {
            root.putNull("alertChannels");
        }
        Map<String, WatchedRepos.Watched> watchedByName = new LinkedHashMap<>();
        watched.list().forEach(w -> watchedByName.put(w.name(), w));
        Map<String, RepoScans.Scan> latest = scans.latestScans();
        Map<String, Integer> waiting = scans.waiting();
        Map<String, CodeScans.Scan> codeScans = code.all();
        TreeSet<String> names = new TreeSet<>(watchedByName.keySet());
        names.addAll(latest.keySet());
        names.addAll(waiting.keySet());
        ArrayNode list = root.putArray("repos");
        for (String name : names) {
            ObjectNode r = list.addObject();
            r.put("name", name);
            WatchedRepos.Watched w = watchedByName.get(name);
            r.put("watched", w != null);
            if (w == null) {
                r.putNull("source");
                r.putNull("lastChecked");
                r.putNull("lastError");
            } else {
                r.put("source", w.source().name().toLowerCase(java.util.Locale.ROOT));
                r.put("addedAt", w.addedAt().toString());
                putOptional(r, "lastChecked", w.lastChecked().map(Instant::toString));
                putOptional(r, "lastError", w.lastError());
            }
            r.put("waiting", waiting.getOrDefault(name, 0));
            r.put("scanned", latest.containsKey(name));
            putOptional(
                    r,
                    "lastScan",
                    Optional.ofNullable(latest.get(name)).map(sc -> sc.receivedAt().toString()));
            ArrayNode problems = r.putArray("problems");
            if (latest.containsKey(name)) {
                addProblems(problems, scans.decisions(latest.get(name).eventId()));
            }
            CodeScans.Scan cs = codeScans.get(name);
            if (cs == null) {
                r.putNull("code");
            } else {
                addCode(r.putObject("code"), name, cs);
            }
        }
        return root;
    }

    /** One repository's latest code check (FR-22); every text in it is untrusted. */
    private static void addCode(ObjectNode out, String repo, CodeScans.Scan cs) {
        out.put("status", cs.status().name().toLowerCase(java.util.Locale.ROOT));
        out.put("startedAt", cs.startedAt().toString());
        putOptional(out, "finishedAt", cs.finishedAt().map(Instant::toString));
        putOptional(out, "error", cs.error());
        ArrayNode list = out.putArray("findings");
        for (CodeFinding f : cs.findings()) {
            ObjectNode n = list.addObject();
            n.put("rule", f.rule());
            n.put("ruleName", f.rule().substring(f.rule().lastIndexOf('.') + 1));
            n.put("path", f.path());
            n.put("line", f.line());
            n.put("severity", f.severity().name());
            n.put("message", f.message());
            putOptional(n, "cwe", f.cwe());
            putOptional(n, "url", codeUrl(repo, cs.head(), f));
        }
    }

    /** The GitHub address of a finding's line, built only from checked parts. */
    static Optional<String> codeUrl(String repo, String head, CodeFinding f) {
        if (!COMMIT.matcher(head).matches() || !CodeFinding.safePath(f.path())) {
            return Optional.empty();
        }
        StringBuilder path = new StringBuilder();
        for (String part : f.path().split("/")) {
            if (path.length() > 0) {
                path.append('/');
            }
            path.append(
                    java.net.URLEncoder.encode(part, java.nio.charset.StandardCharsets.UTF_8)
                            .replace("+", "%20"));
        }
        return Optional.of(
                "https://github.com/" + repo + "/blob/" + head + "/" + path + "#L" + f.line());
    }

    private static void addProblems(ArrayNode out, java.util.List<RepoScans.Decision> rows) {
        Map<String, ObjectNode> byFinding = new LinkedHashMap<>();
        for (RepoScans.Decision d : rows) {
            ObjectNode p =
                    byFinding.computeIfAbsent(
                            d.findingId(),
                            id -> {
                                ObjectNode n = out.addObject();
                                n.put("findingId", id);
                                JsonNode facts = parse(d.inputJson());
                                for (String key :
                                        new String[] {
                                            "advisory",
                                            "package",
                                            "version",
                                            "ecosystem",
                                            "severity",
                                            "reachability",
                                            "fixedVersion"
                                        }) {
                                    n.put(key, facts.path(key).asText(""));
                                }
                                n.put("direct", facts.path("direct").asBoolean(false));
                                n.putNull("fixUrl");
                                n.putNull("issueUrl");
                                n.putArray("actions");
                                return n;
                            });
            ((ArrayNode) p.get("actions"))
                    .addObject()
                    .put("action", d.action().name())
                    .put("outcome", d.outcome().name());
            Optional<String> url = githubUrl(d.detail());
            boolean worked = d.outcome() == Outcome.SUCCEEDED || d.outcome() == Outcome.DUPLICATE;
            if (url.isPresent() && d.action() == ActionType.OPEN_FIX_PR && worked) {
                p.put("fixUrl", url.get());
            } else if (url.isPresent()
                    && (d.action() == ActionType.OPEN_TICKET
                            || (d.action() == ActionType.OPEN_FIX_PR
                                    && d.outcome() == Outcome.FAILED))) {
                p.put("issueUrl", url.get());
            }
        }
    }

    /** The GitHub address an action detail ends with; anything else is ignored. */
    static Optional<String> githubUrl(String detail) {
        int space = detail.lastIndexOf(' ');
        Matcher m = GITHUB_URL.matcher(detail.substring(space + 1));
        return m.matches() ? Optional.of(m.group()) : Optional.empty();
    }

    private static void putOptional(ObjectNode node, String key, Optional<String> value) {
        if (value.isPresent()) {
            node.put(key, value.get());
        } else {
            node.putNull(key);
        }
    }

    /** The active policy text, one entry per line, so the page can mark the lines that fired. */
    ObjectNode policy() {
        ObjectNode root = JSON.createObjectNode();
        Optional<PolicyVersions.Stored> stored = policies.latest();
        if (stored.isEmpty()) {
            root.putNull("policy");
            return root;
        }
        ObjectNode p = root.putObject("policy");
        p.put("hash", stored.get().hash());
        p.put("activatedAt", stored.get().activatedAt().toString());
        ArrayNode lines = p.putArray("lines");
        String[] text = stored.get().text().split("\\R", -1);
        int last = text.length;
        while (last > 0 && text[last - 1].isBlank()) {
            last--;
        }
        for (int i = 0; i < last; i++) {
            ObjectNode line = lines.addObject();
            line.put("n", i + 1);
            line.put("text", text[i]);
            String t = text[i].strip();
            line.put("comment", t.isEmpty() || t.startsWith("#"));
        }
        return root;
    }

    ObjectNode summary() {
        ObjectNode root = JSON.createObjectNode();
        root.put("generatedAt", Instant.now().toString());
        ObjectNode q = root.putObject("queue");
        q.put("queued", queue.count(EventQueue.Status.QUEUED));
        q.put("leased", queue.count(EventQueue.Status.LEASED));
        q.put("done", queue.count(EventQueue.Status.DONE));
        q.put("dead", queue.count(EventQueue.Status.DEAD));
        root.put("decisions", audit.decisions());
        ObjectNode actions = root.putObject("actions");
        audit.actionCounts()
                .forEach(
                        (action, outcomes) -> {
                            ObjectNode row = actions.putObject(action.name());
                            for (Outcome o : Outcome.values()) {
                                row.put(o.name(), outcomes.get(o));
                            }
                        });
        Outbox.Counts sent = outbox.counts();
        ObjectNode o = root.putObject("outbox");
        o.put("sent", sent.sent());
        o.put("pending", sent.pending());
        o.put("retrying", sent.retrying());
        ObjectNode rep = root.putObject("reports");
        rep.put("count", reports.count());
        Optional<LocalDate> latest = reports.latest();
        if (latest.isPresent()) {
            rep.put("latest", latest.get().toString());
        } else {
            rep.putNull("latest");
        }
        Optional<PolicyVersions.Stored> stored = policies.latest();
        if (stored.isEmpty()) {
            root.putNull("policy");
        } else {
            ObjectNode p = root.putObject("policy");
            p.put("hash", stored.get().hash());
            p.put("activatedAt", stored.get().activatedAt().toString());
            p.put(
                    "rules",
                    PolicyCompiler.compile(stored.get().text())
                            .policy()
                            .map(pol -> pol.rules().size())
                            .orElse(0));
        }
        return root;
    }

    ArrayNode findings() {
        ArrayNode out = JSON.createArrayNode();
        for (AuditQueries.FindingStatus f : audit.findings()) {
            ObjectNode node = out.addObject();
            node.put("repo", f.repo());
            node.put("findingId", f.findingId());
            JsonNode facts = parse(f.inputJson());
            for (String key :
                    new String[] {
                        "advisory", "package", "version", "ecosystem", "severity", "reachability"
                    }) {
                node.put(key, facts.path(key).asText(""));
            }
            node.put("direct", facts.path("direct").asBoolean(false));
            if (facts.path("cvss").isNumber()) {
                node.put("cvss", facts.path("cvss").asDouble());
            } else {
                node.putNull("cvss");
            }
            node.put("fixedVersion", facts.path("fixedVersion").asText(""));
            node.put("lastTime", f.lastTime().toString());
            node.put("lastAction", f.lastAction().name());
            node.put("lastOutcome", f.lastOutcome().name());
            ArrayNode done = node.putArray("done");
            f.done().stream().map(Enum::name).sorted().forEach(done::add);
        }
        return out;
    }

    /** The latest finished library and code checks, newest first, for the History page. */
    ArrayNode checks(Map<String, String> query) {
        int limit = 30;
        String rawLimit = query.get("limit");
        if (rawLimit != null) {
            try {
                limit = Integer.parseInt(rawLimit);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("limit must be a whole number");
            }
        }
        Optional<String> repo =
                Optional.ofNullable(query.get("repo"))
                        .filter(r -> !r.isEmpty())
                        .map(Checks::repository);
        ArrayNode out = JSON.createArrayNode();
        for (CheckLog.Entry e : checkLog.recent(limit, repo)) {
            ObjectNode n = out.addObject();
            n.put("time", e.time().toString());
            n.put("repo", e.repo());
            n.put("kind", e.kind().name().toLowerCase(java.util.Locale.ROOT));
            putOptional(n, "commit", e.commit());
            n.put("ok", e.ok());
            n.put("problems", e.problems());
            n.put("detail", e.detail());
        }
        return out;
    }

    ObjectNode audit(Map<String, String> query) {
        int limit = DEFAULT_LIMIT;
        String rawLimit = query.get("limit");
        if (rawLimit != null) {
            try {
                limit = Integer.parseInt(rawLimit);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("limit must be a whole number");
            }
        }
        Optional<String> repo =
                Optional.ofNullable(query.get("repo"))
                        .filter(r -> !r.isEmpty())
                        .map(Checks::repository);
        boolean showDuplicates = "show".equals(query.get("duplicates"));
        ObjectNode root = JSON.createObjectNode();
        ArrayNode rows = root.putArray("rows");
        for (AuditQueries.Row r : audit.recent(limit, repo, showDuplicates)) {
            ObjectNode n = rows.addObject();
            n.put("id", r.id());
            n.put("time", r.time().toString());
            n.put("eventId", r.eventId());
            n.put("repo", r.repo());
            n.put("findingId", r.findingId());
            n.put("policyHash", r.policyHash());
            ArrayNode lines = n.putArray("ruleLines");
            r.ruleLines().forEach(lines::add);
            n.put("action", r.action().name());
            n.put("outcome", r.outcome().name());
            n.put("detail", r.detail());
        }
        root.put("duplicatesHidden", showDuplicates ? 0 : audit.count(repo, Outcome.DUPLICATE));
        return root;
    }

    private static JsonNode parse(String json) {
        try {
            return JSON.readTree(json);
        } catch (JsonProcessingException e) {
            return JSON.createObjectNode();
        }
    }
}
