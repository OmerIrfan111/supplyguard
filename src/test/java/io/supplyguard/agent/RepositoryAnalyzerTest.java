package io.supplyguard.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.analyzer.AdvisoryCache;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.llm.Assessment;
import io.supplyguard.llm.LlmClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-5 to FR-9, UC-1. Real analysis of a repository held by the GitHub mock. Partitions. manifest:
 * requirements.txt, package-lock.json, package.json only; reachability: static reachable, static
 * not reachable, unknown asked to the model; model: none, answers.
 */
@Tag("blackbox")
class RepositoryAnalyzerTest {
    private static final String REPO = "me/demo";

    private static Advisory adv(
            String id,
            Ecosystem eco,
            String pkg,
            String range,
            Set<String> functions,
            double cvss) {
        return new Advisory(
                id,
                Set.of(),
                eco,
                pkg,
                List.of(range),
                List.of(),
                functions,
                OptionalDouble.of(cvss),
                Optional.empty(),
                "summary " + id,
                Instant.parse("2026-12-01T00:00:00Z"));
    }

    private static final List<Advisory> FEED =
            List.of(
                    adv(
                            "GHSA-aaaa-aaaa-aaaa",
                            Ecosystem.PYPI,
                            "pyyaml",
                            "<5.4",
                            Set.of("load"),
                            9.8),
                    adv(
                            "GHSA-bbbb-bbbb-bbbb",
                            Ecosystem.NPM,
                            "lodash",
                            "<4.17.21",
                            Set.of("template"),
                            7.2),
                    adv("GHSA-cccc-cccc-cccc", Ecosystem.NPM, "minimist", "<1.2.6", Set.of(), 5.6));

    /** Answers queries from a fixed list. */
    static final class FixedSource implements AdvisorySource {
        final List<Collection<Dependency>> queries = new ArrayList<>();

        @Override
        public List<Advisory> fetchChanges(Instant since) {
            return FEED;
        }

        @Override
        public List<Advisory> query(Collection<Dependency> dependencies) {
            queries.add(List.copyOf(dependencies));
            return FEED;
        }
    }

    private static MockGitHub repo() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo(
                REPO,
                "main",
                Map.of(
                        "requirements.txt", "pyyaml==5.3\n",
                        "app/main.py", "import yaml\n\ncfg = yaml.load(open('c'))\n",
                        "package.json",
                                "{\"dependencies\":{\"lodash\":\"4.17.20\",\"minimist\":\"1.2.5\"}}",
                        "src/index.js",
                                "const _ = require('lodash');\n_.map([1], x => x);\nconst m = require('minimist');\n",
                        "README.md", "yaml.load is mentioned here but is not code"));
        return gh;
    }

    private static TelemetryRecord push(MockGitHub gh) {
        return new TelemetryRecord(
                "e1",
                EventType.PUSH,
                REPO,
                Map.of("sha", gh.branchHead(REPO, "main").orElseThrow()),
                Instant.now());
    }

    @Test
    void uc1_findingsCarryStaticReachabilityAndSeverity() {
        MockGitHub gh = repo();
        AdvisoryCache cache = new AdvisoryCache();
        RepositoryAnalyzer a =
                new RepositoryAnalyzer(gh, new FixedSource(), cache, Optional.empty());
        Analyzer.Analysis result = a.analyse(push(gh));
        assertEquals(3, result.inventory().size());
        Finding yaml = find(result, "pyyaml");
        assertEquals(Reachability.REACHABLE, yaml.reachability());
        assertEquals("app/main.py", yaml.evidence().get(0).file());
        assertEquals(3, yaml.evidence().get(0).line());
        assertEquals(Severity.CRITICAL, yaml.severity());
        assertEquals(Reachability.NOT_REACHABLE, find(result, "lodash").reachability());
        assertEquals(Reachability.UNKNOWN, find(result, "minimist").reachability());
        assertTrue(cache.find("GHSA-aaaa-aaaa-aaaa", Ecosystem.PYPI, "pyyaml").isPresent());
        assertTrue(result.assessments().isEmpty());
    }

    @Test
    void fr9_modelIsAskedOnlyForUnknownFindings() {
        MockGitHub gh = repo();
        List<String> asked = new ArrayList<>();
        LlmClient model =
                r -> {
                    asked.add(r.packageName());
                    return new Assessment(
                            Reachability.UNKNOWN,
                            Optional.empty(),
                            Set.of(ActionType.OPEN_FIX_PR),
                            "unsure");
                };
        RepositoryAnalyzer a =
                new RepositoryAnalyzer(
                        gh, new FixedSource(), new AdvisoryCache(), Optional.of(model));
        Analyzer.Analysis result = a.analyse(push(gh));
        assertEquals(List.of("minimist"), asked);
        Finding m = find(result, "minimist");
        assertEquals(
                Set.of(ActionType.OPEN_FIX_PR), result.assessments().get(m.id()).proposedActions());
    }

    private static Finding find(Analyzer.Analysis a, String pkg) {
        return a.findings().stream()
                .filter(f -> f.dependency().name().equals(pkg))
                .findFirst()
                .orElseThrow();
    }
}
