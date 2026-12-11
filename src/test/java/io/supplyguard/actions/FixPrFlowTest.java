package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.github.MockGitHub;
import io.supplyguard.github.NewPullRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T7.3 to T7.6, FR-14, FR-15, NFR-9. Partitions. tests: first version passes, first fails and
 * second passes, both fail; crash: none, after the branch was pushed but before the pull request;
 * lockfile: unchanged, changed by install; manifest: missing package.
 */
@Tag("blackbox")
class FixPrFlowTest {
    private static final String REPO = "me/demo";
    private static final String HASH = "d".repeat(64);
    @TempDir Path dir;

    private static Finding finding() {
        return new Finding(
                REPO + "|GHSA-35jh-r3h4-6jhm|lodash@4.17.20",
                REPO,
                "GHSA-35jh-r3h4-6jhm",
                new Dependency(Ecosystem.NPM, "lodash", "4.17.20", true, Optional.empty()),
                Reachability.REACHABLE,
                Severity.CRITICAL,
                OptionalDouble.of(9.1),
                Optional.of("4.17.21"),
                List.of(new Evidence("src/index.js", 3)));
    }

    private static Decision decision(Finding f) {
        return new Decision(f.id(), List.of(new OpenFixPr(f.id())), List.of(4), HASH);
    }

    private MockGitHub repo() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo(
                REPO,
                "main",
                Map.of(
                        "package.json",
                                "{\n  \"dependencies\": {\n    \"lodash\": \"4.17.20\"\n  }\n}\n",
                        "package-lock.json", "{\"lockfileVersion\":3}",
                        "src/index.js", "const _ = require('lodash');\n\n_.template(x);\n"));
        return gh;
    }

    /** Copies the branch into a folder, like a clone. */
    private Checkout checkout(MockGitHub gh) {
        return (repo, branch) -> {
            Path ws = Files.createTempDirectory(dir, "ws");
            for (var e : gh.files(repo, branch).entrySet()) {
                Path p = ws.resolve(e.getKey());
                Files.createDirectories(p.getParent());
                Files.writeString(p, e.getValue());
            }
            return ws;
        };
    }

    /** Passes or fails per call, and rewrites the lockfile like an install would. */
    private static final class ScriptedTests implements TestRunner {
        final List<Boolean> outcomes;
        int calls;

        ScriptedTests(Boolean... outcomes) {
            this.outcomes = new ArrayList<>(List.of(outcomes));
        }

        @Override
        public TestResult run(Path workspace, AppConfig.TestSettings settings) {
            calls++;
            try {
                Files.writeString(
                        workspace.resolve("package-lock.json"),
                        "{\"lockfileVersion\":3,\"updated\":" + calls + "}");
            } catch (IOException e) {
                throw new ServiceException("io", e);
            }
            boolean pass = outcomes.remove(0);
            return new TestResult(
                    pass ? 0 : 1, false, pass ? "12 passed" : "1 failed", Duration.ofSeconds(3));
        }
    }

    private static FixPrFlow flow(MockGitHub gh, Checkout co, TestRunner tests) {
        return new FixPrFlow(gh, co, tests, repo -> Optional.empty());
    }

    @Test
    void t73_passingTestsOpenOnePullRequestWithTheReasons() {
        MockGitHub gh = repo();
        Finding f = finding();
        FixPrFlow.Result r =
                flow(gh, checkout(gh), new ScriptedTests(true))
                        .open(f, List.of("4.17.21", "4.17.22"), decision(f));
        assertTrue(r.url().isPresent());
        assertEquals(1, gh.pullRequests().size());
        NewPullRequest pr = gh.pullRequests().get(0);
        assertEquals("main", pr.base());
        assertTrue(pr.head().startsWith("supplyguard/"));
        for (String part :
                List.of(
                        "GHSA-35jh-r3h4-6jhm",
                        "4.17.20",
                        "4.17.21",
                        "CRITICAL",
                        "REACHABLE",
                        "src/index.js:3",
                        "line 4",
                        HASH.substring(0, 12),
                        "12 passed")) {
            assertTrue(pr.body().contains(part), part);
        }
        Map<String, String> branch = gh.files(REPO, pr.head());
        assertTrue(branch.get("package.json").contains("\"lodash\": \"4.17.21\""));
        assertTrue(branch.get("package-lock.json").contains("updated"));
        assertTrue(gh.files(REPO, "main").get("package.json").contains("4.17.20"));
    }

    @Test
    void t74_firstVersionFailsSecondPasses() {
        MockGitHub gh = repo();
        Finding f = finding();
        FixPrFlow.Result r =
                flow(gh, checkout(gh), new ScriptedTests(false, true))
                        .open(f, List.of("4.17.21", "4.17.22"), decision(f));
        assertEquals(2, r.attempts().size());
        assertFalse(r.attempts().get(0).passed());
        assertTrue(r.attempts().get(1).passed());
        assertTrue(gh.pullRequests().get(0).body().contains("4.17.22"));
        assertEquals(
                1, gh.branches(REPO).stream().filter(b -> b.startsWith("supplyguard/")).count());
        assertTrue(r.summary().contains("4.17.21") && r.summary().contains("4.17.22"));
    }

    @Test
    void t75_bothVersionsFailLeaveNoBranchOrPullRequest() {
        MockGitHub gh = repo();
        Finding f = finding();
        FixPrFlow.Result r =
                flow(gh, checkout(gh), new ScriptedTests(false, false))
                        .open(f, List.of("4.17.21", "4.17.22", "4.18.0"), decision(f));
        assertTrue(r.url().isEmpty());
        assertEquals(2, r.attempts().size());
        assertTrue(gh.pullRequests().isEmpty());
        assertTrue(gh.branches(REPO).stream().noneMatch(b -> b.startsWith("supplyguard/")));
    }

    @Test
    void t76_crashAfterPushOpensExactlyOnePullRequestOnRestart() {
        MockGitHub gh = repo();
        Finding f = finding();
        gh.failNextPullRequest();
        assertThrows(
                ServiceException.class,
                () ->
                        flow(gh, checkout(gh), new ScriptedTests(true))
                                .open(f, List.of("4.17.21"), decision(f)));
        assertTrue(gh.pullRequests().isEmpty());
        assertEquals(
                1, gh.branches(REPO).stream().filter(b -> b.startsWith("supplyguard/")).count());
        flow(gh, checkout(gh), new ScriptedTests(true)).open(f, List.of("4.17.21"), decision(f));
        flow(gh, checkout(gh), new ScriptedTests(true)).open(f, List.of("4.17.21"), decision(f));
        assertEquals(1, gh.pullRequests().size());
    }

    @Test
    void fr14_noCandidateOrUneditableManifestOpensNothing() {
        MockGitHub gh = repo();
        Finding f = finding();
        ScriptedTests tests = new ScriptedTests();
        assertTrue(flow(gh, checkout(gh), tests).open(f, List.of(), decision(f)).url().isEmpty());
        MockGitHub empty = new MockGitHub();
        empty.addRepo(REPO, "main", Map.of("package.json", "{}"));
        FixPrFlow.Result r =
                flow(empty, checkout(empty), tests).open(f, List.of("4.17.21"), decision(f));
        assertTrue(r.url().isEmpty());
        assertEquals(0, tests.calls);
        assertTrue(empty.branches(REPO).stream().noneMatch(b -> b.startsWith("supplyguard/")));
    }
}
