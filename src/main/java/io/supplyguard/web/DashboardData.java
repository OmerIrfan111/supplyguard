package io.supplyguard.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.supplyguard.core.Checks;
import io.supplyguard.core.Outcome;
import io.supplyguard.policy.PolicyCompiler;
import io.supplyguard.store.AuditQueries;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.PolicyVersions;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Builds the dashboard's JSON documents from the database. Stateless apart from its stores. */
final class DashboardData {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int DEFAULT_LIMIT = 100;

    private final EventQueue queue;
    private final AuditQueries audit;
    private final PolicyVersions policies;

    DashboardData(Database db) {
        this.queue = new EventQueue(db);
        this.audit = new AuditQueries(db);
        this.policies = new PolicyVersions(db);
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
