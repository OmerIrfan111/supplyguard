package io.supplyguard.actions;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Finding;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.TextSanitizer;
import io.supplyguard.github.GitHubClient;
import io.supplyguard.github.NewPullRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens a tested upgrade pull request for a finding (FR-14, FR-15, NFR-9, UC-1).
 *
 * <p>For each candidate version, at most two: create an agent branch from the default branch,
 * change only the manifest line, copy the branch locally, run the tests in the sandbox, and copy
 * back the lockfile the install updated. If the tests pass, open one pull request whose body gives
 * the reason, the rule, the versions and the test result. If they fail, delete the branch and try
 * the next version. If every attempt fails, nothing is left behind and the caller alerts.
 *
 * <p>Idempotent across crashes (T7.6): a hidden marker in the pull request body is looked up first,
 * and a branch left by an earlier attempt is reused instead of recreated, so a restart opens
 * exactly one pull request.
 *
 * <p>Thread safety: no mutable state of its own; callers handle one finding per repository at a
 * time, as the event queue guarantees.
 */
public final class FixPrFlow {
    private static final Logger LOG = LoggerFactory.getLogger(FixPrFlow.class);
    private static final int MAX_ATTEMPTS = 2;
    private static final int BODY_OUTPUT_CHARS = 1_500;

    /**
     * One tried version.
     *
     * @param version the version tried
     * @param passed whether the tests passed
     * @param summary short description of the result
     */
    public record Attempt(String version, boolean passed, String summary) {}

    /**
     * How the flow ended.
     *
     * @param url the pull request, if one is open
     * @param attempts versions tried, in order
     * @param summary one line per attempt, for audit and alerts
     */
    public record Result(Optional<String> url, List<Attempt> attempts, String summary) {
        /**
         * Copies the attempts.
         *
         * @param url the pull request
         * @param attempts versions tried
         * @param summary result text
         * @requires no argument is null
         * @ensures attempts() is unmodifiable
         */
        public Result {
            attempts = List.copyOf(attempts);
        }
    }

    private final GitHubClient github;
    private final Checkout checkout;
    private final TestRunner tests;
    private final Function<String, Optional<AppConfig.TestSettings>> settings;

    /**
     * Creates the flow.
     *
     * @param github GitHub access
     * @param checkout copies branches locally
     * @param tests runs tests in the sandbox
     * @param settings test settings by repository; the ecosystem defaults apply when empty
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is done yet
     */
    public FixPrFlow(
            GitHubClient github,
            Checkout checkout,
            TestRunner tests,
            Function<String, Optional<AppConfig.TestSettings>> settings) {
        this.github = Objects.requireNonNull(github, "github");
        this.checkout = Objects.requireNonNull(checkout, "checkout");
        this.tests = Objects.requireNonNull(tests, "tests");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Tries to open the fix.
     *
     * @param finding a finding of a direct dependency
     * @param candidates safe versions, lowest first
     * @param decision the decision that chose the fix, for the explanation
     * @return the pull request, or none with the attempts made
     * @throws ServiceException if GitHub fails; branches already pushed are kept so a retry reuses
     *     them
     * @requires decision is about finding
     * @ensures at most one open pull request carries the finding's marker; no branch is left for a
     *     version whose tests failed
     */
    public Result open(Finding finding, List<String> candidates, Decision decision) {
        String repo = finding.repo();
        String marker = marker(finding);
        Optional<String> existing = github.findByMarker(repo, marker);
        if (existing.isPresent()) {
            return new Result(existing, List.of(), "pull request already open");
        }
        String base = github.defaultBranch(repo);
        String manifest =
                finding.dependency().ecosystem() == Ecosystem.NPM
                        ? "package.json"
                        : "requirements.txt";
        Optional<String> original = github.readFile(repo, base, manifest);
        List<Attempt> attempts = new ArrayList<>();
        for (String version : candidates.stream().limit(MAX_ATTEMPTS).toList()) {
            Optional<String> edited = original.flatMap(t -> edit(finding, t, version));
            if (edited.isEmpty()) {
                attempts.add(
                        new Attempt(
                                version,
                                false,
                                manifest + " does not pin " + finding.dependency().name()));
                break;
            }
            String branch = branch(finding, version);
            if (github.branchHead(repo, branch).isEmpty()) {
                String head =
                        github.branchHead(repo, base)
                                .orElseThrow(
                                        () -> new ServiceException("No default branch head", null));
                github.createBranch(repo, branch, head);
                github.writeFile(
                        repo, branch, manifest, edited.get(), commitMessage(finding, version));
            }
            TestResult result = test(finding, repo, branch);
            String summary =
                    (result.passed()
                                    ? "tests passed"
                                    : result.timedOut() ? "tests timed out" : "tests failed")
                            + " in "
                            + result.duration().toSeconds()
                            + " s";
            attempts.add(new Attempt(version, result.passed(), summary));
            if (result.passed()) {
                String url =
                        github.openPullRequest(
                                new NewPullRequest(
                                        repo,
                                        branch,
                                        base,
                                        "Upgrade "
                                                + finding.dependency().name()
                                                + " to "
                                                + version
                                                + " ("
                                                + finding.advisoryId()
                                                + ")",
                                        body(
                                                finding, decision, version, result, attempts,
                                                marker)));
                LOG.info("Opened fix {} for {}", url, finding.id());
                return new Result(Optional.of(url), attempts, summarise(attempts));
            }
            github.deleteBranch(repo, branch);
        }
        return new Result(
                Optional.empty(),
                attempts,
                attempts.isEmpty() ? "no safe version to upgrade to" : summarise(attempts));
    }

    /**
     * The hidden text that identifies a finding's pull request.
     *
     * @param finding the finding
     * @return an HTML comment holding a hash of the finding id
     * @requires finding is not null
     * @ensures equal findings give equal markers
     */
    public static String marker(Finding finding) {
        return "<!-- supplyguard:fix:" + hash(finding.id()) + " -->";
    }

    private TestResult test(Finding finding, String repo, String branch) {
        AppConfig.TestSettings s =
                settings.apply(repo)
                        .orElseGet(
                                () -> DockerTestRunner.defaults(finding.dependency().ecosystem()));
        Path ws = null;
        try {
            ws = checkout.checkout(repo, branch);
            Optional<String> lockBefore = github.readFile(repo, branch, lockfile(finding));
            TestResult result = tests.run(ws, s);
            Path lock = ws.resolve(lockfile(finding));
            if (result.passed() && Files.isRegularFile(lock)) {
                String after = Files.readString(lock, StandardCharsets.UTF_8);
                if (lockBefore.isPresent() && !lockBefore.get().equals(after)) {
                    github.writeFile(
                            repo, branch, lockfile(finding), after, "Update " + lockfile(finding));
                }
            }
            return result;
        } catch (IOException e) {
            throw new ServiceException("Cannot prepare the test workspace", e);
        } finally {
            delete(ws);
        }
    }

    private static String lockfile(Finding f) {
        return f.dependency().ecosystem() == Ecosystem.NPM
                ? "package-lock.json"
                : "requirements.lock";
    }

    private static Optional<String> edit(Finding f, String text, String version) {
        return f.dependency().ecosystem() == Ecosystem.NPM
                ? DependencyEditor.editPackageJson(text, f.dependency().name(), version)
                : DependencyEditor.editRequirements(text, f.dependency().name(), version);
    }

    private static String branch(Finding f, String version) {
        String name =
                f.dependency().name().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "-");
        String v = version.replaceAll("[^A-Za-z0-9._-]", "-");
        return NewPullRequest.BRANCH_PREFIX
                + "fix-"
                + name
                + "-"
                + v
                + "-"
                + hash(f.id()).substring(0, 8);
    }

    private static String commitMessage(Finding f, String version) {
        return "Upgrade "
                + f.dependency().name()
                + " from "
                + f.dependency().version()
                + " to "
                + version
                + "\n\nFixes "
                + f.advisoryId()
                + ". Change made by SupplyGuard.";
    }

    private static String body(
            Finding f,
            Decision d,
            String version,
            TestResult result,
            List<Attempt> attempts,
            String marker) {
        StringBuilder sb = new StringBuilder();
        sb.append("## Why\n");
        sb.append("`")
                .append(f.dependency().name())
                .append("` ")
                .append(f.dependency().version())
                .append(" is affected by ")
                .append(f.advisoryId())
                .append(".\n\n");
        sb.append("- Severity: ").append(f.severity());
        f.cvss().ifPresent(c -> sb.append(" (CVSS ").append(c).append(")"));
        sb.append("\n- Reachability: ").append(f.reachability());
        if (!f.evidence().isEmpty()) {
            Evidence e = f.evidence().get(0);
            sb.append(", used at `").append(e.file()).append(":").append(e.line()).append("`");
        }
        sb.append("\n- Policy: rule on line ");
        sb.append(
                d.ruleLines().isEmpty()
                        ? "(default)"
                        : d.ruleLines().stream()
                                .map(String::valueOf)
                                .reduce((a, b) -> a + ", " + b)
                                .orElse(""));
        sb.append(", policy ").append(d.policyHash(), 0, 12).append("\n\n");
        sb.append("## Change\n")
                .append(f.dependency().version())
                .append(" -> ")
                .append(version)
                .append("\n\n");
        sb.append("## Tests\n");
        for (Attempt a : attempts) {
            sb.append("- ").append(a.version()).append(": ").append(a.summary()).append('\n');
        }
        sb.append("\n```\n")
                .append(TextSanitizer.clean(result.output(), BODY_OUTPUT_CHARS))
                .append("\n```\n\n");
        sb.append("Please review before merging. SupplyGuard never merges.\n")
                .append(marker)
                .append('\n');
        return sb.toString();
    }

    private static String summarise(List<Attempt> attempts) {
        return String.join(
                "; ", attempts.stream().map(a -> a.version() + ": " + a.summary()).toList());
    }

    private static String hash(String s) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    private static void delete(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            LOG.warn("Could not delete workspace {}", dir);
        }
    }
}
