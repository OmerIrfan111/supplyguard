package io.supplyguard.agent;

import io.supplyguard.adt.Version;
import io.supplyguard.analyzer.AdvisoryCache;
import io.supplyguard.analyzer.AdvisoryMatcher;
import io.supplyguard.analyzer.AdvisoryMerger;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.analyzer.PackageJsonParser;
import io.supplyguard.analyzer.PackageLockParser;
import io.supplyguard.analyzer.ReachabilityAnalyzer;
import io.supplyguard.analyzer.RequirementsParser;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.decider.ReachabilityCombiner;
import io.supplyguard.decider.SeverityCalculator;
import io.supplyguard.github.GitHubClient;
import io.supplyguard.llm.Assessment;
import io.supplyguard.llm.AssessmentRequest;
import io.supplyguard.llm.LlmClient;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Analyses a real repository for one event (FR-5 to FR-9, UC-1): reads its manifests and source
 * from GitHub, asks the advisory source about its packages, matches versions, decides reachability
 * statically, asks the model only when the static answer is UNKNOWN, and scores severity.
 *
 * <p>Repository content is untrusted: it is parsed as text and never executed. Reading is bounded:
 * at most {@link #MAX_SOURCE_FILES} source files of at most {@link #MAX_FILE_CHARS} characters.
 *
 * <p>Thread safety: no mutable state of its own; the collaborators are thread-safe.
 */
public final class RepositoryAnalyzer implements Analyzer {
    /** Most source files read per event. */
    static final int MAX_SOURCE_FILES = 400;

    /** Largest source file read. */
    static final int MAX_FILE_CHARS = 200_000;

    private static final int MAX_SNIPPETS = 5;
    private static final int MAX_SNIPPET_CHARS = 20_000;

    private final GitHubClient github;
    private final AdvisorySource advisories;
    private final AdvisoryCache cache;
    private final Optional<LlmClient> model;

    /**
     * Creates the analyzer.
     *
     * @param github reads repository files
     * @param advisories answers which advisories name the packages
     * @param cache keeps matched advisories for the fix flow
     * @param model asked about UNKNOWN findings, if present
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is read yet
     */
    public RepositoryAnalyzer(
            GitHubClient github,
            AdvisorySource advisories,
            AdvisoryCache cache,
            Optional<LlmClient> model) {
        this.github = Objects.requireNonNull(github, "github");
        this.advisories = Objects.requireNonNull(advisories, "advisories");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.model = Objects.requireNonNull(model, "model");
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Analyzer}
     * @ensures as stated by {@link Analyzer}; no repository file is executed
     */
    @Override
    public Analysis analyse(TelemetryRecord record) {
        String repo = record.repo();
        String ref =
                Optional.ofNullable(record.attributes().get("sha"))
                        .orElseGet(
                                () ->
                                        github.branchHead(repo, github.defaultBranch(repo))
                                                .orElseThrow(
                                                        () ->
                                                                new IllegalStateException(
                                                                        "No default branch for "
                                                                                + repo)));
        List<String> paths = github.listFiles(repo, ref);
        List<Dependency> inventory = inventory(repo, ref, paths);
        if (inventory.isEmpty()) {
            return new Analysis(List.of(), List.of());
        }
        List<Advisory> found = AdvisoryMerger.merge(advisories.query(inventory));
        cache.putAll(found);
        List<Finding> matched = AdvisoryMatcher.match(repo, inventory, found);
        Map<Ecosystem, Map<String, String>> sources = new HashMap<>();
        List<Finding> findings = new ArrayList<>();
        Map<String, Assessment> assessments = new HashMap<>();
        for (Finding f : matched) {
            Ecosystem eco = f.dependency().ecosystem();
            Advisory adv = cache.find(f.advisoryId(), eco, f.dependency().name()).orElseThrow();
            Map<String, String> code =
                    sources.computeIfAbsent(eco, e -> sources(repo, ref, paths, e));
            ReachabilityAnalyzer.Result stat =
                    ReachabilityAnalyzer.analyze(
                            eco, f.dependency().name(), adv.vulnerableFunctions(), code);
            Optional<Assessment> opinion = Optional.empty();
            if (stat.reachability() == Reachability.UNKNOWN && model.isPresent()) {
                opinion =
                        Optional.of(
                                model.get()
                                        .assess(
                                                new AssessmentRequest(
                                                        f.id(),
                                                        f.dependency().name(),
                                                        adv.summary(),
                                                        adv.vulnerableFunctions(),
                                                        snippets(code, f.dependency().name()))));
                assessments.put(f.id(), opinion.get());
            }
            Reachability reach =
                    ReachabilityCombiner.combine(stat, f.dependency().direct(), opinion);
            List<Evidence> evidence =
                    reach != Reachability.REACHABLE
                            ? List.of()
                            : !stat.evidence().isEmpty()
                                    ? stat.evidence()
                                    : opinion.flatMap(Assessment::evidence).stream().toList();
            var severity =
                    SeverityCalculator.assess(
                                    adv.cvss(), OptionalDouble.empty(), adv.label(), reach)
                            .severity();
            findings.add(
                    new Finding(
                            f.id(),
                            f.repo(),
                            f.advisoryId(),
                            f.dependency(),
                            reach,
                            severity,
                            f.cvss(),
                            f.fixedVersion(),
                            evidence));
        }
        return new Analysis(inventory, findings, assessments);
    }

    private List<Dependency> inventory(String repo, String ref, List<String> paths) {
        Set<String> present = Set.copyOf(paths);
        Map<String, Dependency> deps = new LinkedHashMap<>();
        if (present.contains("requirements.txt")) {
            RequirementsParser.parse("requirements.txt", p -> github.readFile(repo, ref, p))
                    .dependencies()
                    .forEach(d -> deps.putIfAbsent(key(d), d));
        }
        if (present.contains("package-lock.json")) {
            github.readFile(repo, ref, "package-lock.json")
                    .ifPresent(
                            t ->
                                    PackageLockParser.parse(t)
                                            .nodes()
                                            .forEach(d -> deps.putIfAbsent(key(d), d)));
        } else if (present.contains("package.json")) {
            github.readFile(repo, ref, "package.json")
                    .ifPresent(
                            t ->
                                    PackageJsonParser.parse(t)
                                            .forEach(
                                                    (name, spec) -> {
                                                        if (exact(spec)) {
                                                            Dependency d =
                                                                    new Dependency(
                                                                            Ecosystem.NPM,
                                                                            name,
                                                                            spec,
                                                                            true,
                                                                            Optional.empty());
                                                            deps.putIfAbsent(key(d), d);
                                                        }
                                                    }));
        }
        return List.copyOf(deps.values());
    }

    private static boolean exact(String spec) {
        try {
            Version.parse(Ecosystem.NPM, spec);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String key(Dependency d) {
        return d.ecosystem() + "|" + d.name().toLowerCase(Locale.ROOT) + "|" + d.version();
    }

    private Map<String, String> sources(
            String repo, String ref, List<String> paths, Ecosystem eco) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String p : paths) {
            if (out.size() >= MAX_SOURCE_FILES) {
                break;
            }
            String lower = p.toLowerCase(Locale.ROOT);
            boolean wanted =
                    eco == Ecosystem.PYPI
                            ? lower.endsWith(".py")
                            : lower.matches(".*\\.(js|mjs|cjs|jsx|ts|tsx)$");
            if (!wanted || lower.contains("node_modules/") || lower.contains("site-packages/")) {
                continue;
            }
            github.readFile(repo, ref, p)
                    .filter(t -> t.length() <= MAX_FILE_CHARS)
                    .ifPresent(t -> out.put(p, t));
        }
        return out;
    }

    private static Map<String, String> snippets(Map<String, String> code, String pkg) {
        String needle = pkg.toLowerCase(Locale.ROOT).replace('-', '_');
        Map<String, String> out = new LinkedHashMap<>();
        for (var e : code.entrySet()) {
            String text = e.getValue();
            String lower = text.toLowerCase(Locale.ROOT).replace('-', '_');
            if (out.size() < MAX_SNIPPETS
                    && lower.contains(needle)
                    && text.length() <= MAX_SNIPPET_CHARS) {
                out.put(e.getKey(), text);
            }
        }
        return out;
    }
}
