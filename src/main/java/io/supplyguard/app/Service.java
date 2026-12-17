package io.supplyguard.app;

import io.supplyguard.actions.Checkout;
import io.supplyguard.actions.DockerTestRunner;
import io.supplyguard.actions.FixPrFlow;
import io.supplyguard.actions.GitHubActionAdapter;
import io.supplyguard.actions.TestRunner;
import io.supplyguard.actions.VersionChooser;
import io.supplyguard.adt.RepoGrid;
import io.supplyguard.agent.CommandExecutor;
import io.supplyguard.agent.Engine;
import io.supplyguard.agent.EventHandler;
import io.supplyguard.agent.EventProcessor;
import io.supplyguard.agent.RepositoryAnalyzer;
import io.supplyguard.analyzer.AdvisoryCache;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.codescan.CodeScanner;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Checks;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Finding;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.github.GitHubClient;
import io.supplyguard.intake.FeedPollerAgent;
import io.supplyguard.llm.LlmClient;
import io.supplyguard.notifier.Notifier;
import io.supplyguard.notifier.OutboxDispatcher;
import io.supplyguard.notifier.OutboxNotifier;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.report.ReportScheduler;
import io.supplyguard.store.ActionLedger;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.CheckLog;
import io.supplyguard.store.CodeScans;
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.Outbox;
import io.supplyguard.store.PolicyVersions;
import io.supplyguard.store.WatchedRepos;
import io.supplyguard.store.Watermarks;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The whole agent wired together (Phase 8, UC-1 to UC-5): events go into the durable queue, workers
 * analyse each repository, the active policy decides, GitHub actions run, alerts and reports go
 * through the outbox, and the advisory feed is polled for news.
 *
 * <p>Every outside service is one of {@link Parts}, so tests run the whole service with mocks and
 * nothing leaves the machine. Messages are stored in the outbox first and delivered by {@link
 * #tick()}, so a chat outage never stops the pipeline (T8.4).
 *
 * <p>Thread safety: thread-safe. Workers run on their own threads; enqueue, tick, pollFeed and
 * reloadPolicy may be called from any thread. tick and pollFeed are meant for one scheduler thread.
 */
public final class Service implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(Service.class);
    private static final String FEED = "github-advisories";
    private static final int MAX_CANDIDATES = 2;
    private static final int FEED_ATTEMPTS = 5;

    /**
     * The outside services.
     *
     * @param github GitHub access
     * @param advisories the advisory source
     * @param model the language model, if any
     * @param checkout clones repositories for tests
     * @param tests runs a repository's tests
     * @param deliverers send messages to each channel
     * @param reportsDir where daily reports are saved
     * @param code checks each repository's own code, if set up (FR-24)
     */
    public record Parts(
            GitHubClient github,
            AdvisorySource advisories,
            Optional<LlmClient> model,
            Checkout checkout,
            TestRunner tests,
            Map<Channel, Notifier> deliverers,
            Path reportsDir,
            Optional<CodeScanner> code) {
        /**
         * Validates and copies.
         *
         * @param github GitHub access
         * @param advisories the advisory source
         * @param model the language model, if any
         * @param checkout clones repositories for tests
         * @param tests runs a repository's tests
         * @param deliverers send messages to each channel
         * @param reportsDir where daily reports are saved
         * @param code checks each repository's own code, if set up
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures deliverers cannot be modified
         */
        public Parts {
            Objects.requireNonNull(github, "github");
            Objects.requireNonNull(advisories, "advisories");
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(checkout, "checkout");
            Objects.requireNonNull(tests, "tests");
            deliverers = Map.copyOf(deliverers);
            Objects.requireNonNull(reportsDir, "reportsDir");
            Objects.requireNonNull(code, "code");
        }

        /**
         * The outside services without a code scanner.
         *
         * @param github GitHub access
         * @param advisories the advisory source
         * @param model the language model, if any
         * @param checkout clones repositories for tests
         * @param tests runs a repository's tests
         * @param deliverers send messages to each channel
         * @param reportsDir where daily reports are saved
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures code() is empty
         */
        public Parts(
                GitHubClient github,
                AdvisorySource advisories,
                Optional<LlmClient> model,
                Checkout checkout,
                TestRunner tests,
                Map<Channel, Notifier> deliverers,
                Path reportsDir) {
            this(
                    github,
                    advisories,
                    model,
                    checkout,
                    tests,
                    deliverers,
                    reportsDir,
                    Optional.empty());
        }
    }

    private final AppConfig config;
    private final GitHubClient github;
    private final Clock clock;
    private final EventQueue queue;
    private final PolicyHolder policies;
    private final AdvisoryCache cache = new AdvisoryCache();
    private final Engine engine;
    private final OutboxDispatcher dispatcher;
    private final ReportScheduler reports;
    private final FeedPollerAgent poller;
    private final WatchedRepos watched;
    private final CodeScans codeScans;
    private final Optional<CodeScanFlow> code;

    private Service(
            AppConfig config, Database db, Parts parts, Clock clock, PolicyHolder policies) {
        this.config = config;
        this.github = parts.github();
        this.clock = clock;
        this.policies = policies;
        this.queue = new EventQueue(db);
        this.watched = new WatchedRepos(db);
        watched.syncConfig(config.repos());
        this.codeScans = new CodeScans(db);
        codeScans.forgetInterrupted();
        CheckLog checks = new CheckLog(db);
        this.code = parts.code().map(s -> new CodeScanFlow(parts.checkout(), s, codeScans, checks));
        Outbox outbox = new Outbox(db);
        Notifier notifier = new OutboxNotifier(outbox);
        FixPrFlow flow =
                new FixPrFlow(
                        github,
                        parts.checkout(),
                        parts.tests(),
                        repo ->
                                watched.contains(repo)
                                        ? watched.get(repo).flatMap(WatchedRepos.Watched::test)
                                        : Optional.empty());
        GitHubActionAdapter adapter =
                new GitHubActionAdapter(
                        github,
                        flow,
                        notifier,
                        this::candidates,
                        List.of(Channel.GITHUB, Channel.SLACK));
        CommandExecutor executor =
                new CommandExecutor(new ActionLedger(db), new AuditStore(db), adapter, clock);
        RepoGrid grid = new RepoGrid();
        watched.list().forEach(r -> grid.register(r.name()));
        EventProcessor processor =
                new EventProcessor(
                        new RepositoryAnalyzer(github, parts.advisories(), cache, parts.model()),
                        grid,
                        policies,
                        executor);
        this.engine = new Engine(queue, logged(processor, checks), config.workers());
        this.dispatcher = new OutboxDispatcher(outbox, parts.deliverers(), clock);
        this.reports =
                new ReportScheduler(db, notifier, parts.reportsDir(), config.report(), clock);
        this.poller =
                new FeedPollerAgent(
                        FEED,
                        parts.advisories(),
                        new Watermarks(db),
                        this::onAdvisories,
                        d -> Thread.sleep(d.toMillis()),
                        FEED_ATTEMPTS,
                        clock.instant().minus(Duration.ofDays(7)));
    }

    /**
     * Activates the policy and starts the workers.
     *
     * @param config the configuration
     * @param db the open database
     * @param policyText the policy to activate
     * @param parts the outside services
     * @param clock current time
     * @return the running service
     * @throws ConfigException if the policy has errors
     * @throws NullPointerException if an argument is null
     * @requires db stays open until the service is closed
     * @ensures the policy is active and the workers run
     */
    public static Service start(
            AppConfig config, Database db, String policyText, Parts parts, Clock clock) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(parts, "parts");
        Objects.requireNonNull(clock, "clock");
        PolicyHolder policies = new PolicyHolder(new PolicyVersions(db));
        PolicyHolder.ReloadResult r = policies.reload(policyText);
        if (!r.activated()) {
            throw new ConfigException("The policy has errors: " + r.errors());
        }
        Service s = new Service(config, db, parts, clock, policies);
        s.engine.start();
        return s;
    }

    /** Records each library check, finished or failed, in the History page's list of checks. */
    private static EventHandler logged(EventHandler processor, CheckLog checks) {
        return record -> {
            Optional<String> commit = Optional.ofNullable(record.attributes().get("sha"));
            try {
                processor.handle(record);
            } catch (RuntimeException e) {
                String why =
                        e instanceof RateLimitedException
                                ? readError(record.repo(), e)
                                : "The library check could not be finished. SupplyGuard tries up to "
                                        + EventQueue.MAX_ATTEMPTS
                                        + " times.";
                checks.record(record.repo(), CheckLog.Kind.LIBRARY, commit, false, 0, why);
                throw e;
            }
            int problems = checks.problemsDecidedFor(record.id());
            checks.record(
                    record.repo(),
                    CheckLog.Kind.LIBRARY,
                    commit,
                    true,
                    problems,
                    problems == 0
                            ? "No known security holes in its libraries"
                            : problems
                                    + (problems == 1 ? " library problem" : " library problems")
                                    + " found; the rules decided what to do");
        };
    }

    private List<String> candidates(Finding f) {
        Optional<Advisory> adv =
                cache.find(f.advisoryId(), f.dependency().ecosystem(), f.dependency().name());
        List<String> c =
                adv.map(
                                a ->
                                        VersionChooser.candidates(
                                                a.ecosystem(),
                                                f.dependency().version(),
                                                a.affectedRanges(),
                                                a.fixedVersions(),
                                                MAX_CANDIDATES))
                        .orElse(List.of());
        return c.isEmpty() ? f.fixedVersion().stream().toList() : c;
    }

    private void onAdvisories(List<Advisory> batch) {
        if (batch.isEmpty()) {
            return;
        }
        cache.putAll(batch);
        Instant newest =
                batch.stream().map(Advisory::updated).max(Instant::compareTo).orElseThrow();
        for (WatchedRepos.Watched r : watched.list()) {
            queue.enqueue(
                    new TelemetryRecord(
                            "feed-" + newest.toEpochMilli() + "-" + r.name(),
                            EventType.ADVISORY,
                            r.name(),
                            Map.of("advisory", "feed-" + newest),
                            clock.instant()));
        }
    }

    /**
     * Adds an event to the queue.
     *
     * @param record the event
     * @return true if new, false if it repeated an earlier event
     * @throws NullPointerException if record is null
     * @requires true
     * @ensures the event is stored durably before return
     */
    public boolean enqueue(TelemetryRecord record) {
        return queue.enqueue(record);
    }

    /**
     * Queues a check of each repository's default branch, so changes missed while stopped are seen.
     * The same as {@link #checkRepos}.
     *
     * @return how many repositories were queued
     * @requires true
     * @ensures as {@link #checkRepos}
     */
    public int catchUp() {
        return checkRepos();
    }

    /**
     * Asks GitHub for the latest commit on each watched repository's default branch and queues the
     * ones that changed since the last check (FR-23). This is how new commits are found when no
     * webhook is set up; with a webhook, the same commit is queued under the same key, so it is
     * analysed once.
     *
     * @return how many repositories were queued
     * @requires true
     * @ensures each watched repository's check is recorded; a repository that cannot be read keeps
     *     its last commit and records why
     */
    public int checkRepos() {
        int n = 0;
        for (WatchedRepos.Watched r : watched.list()) {
            if (check(r)) {
                n++;
            }
        }
        return n;
    }

    private boolean check(WatchedRepos.Watched r) {
        String branch;
        Optional<String> head;
        try {
            branch = github.defaultBranch(r.name());
            head = github.branchHead(r.name(), branch);
        } catch (RuntimeException e) {
            LOG.warn("Cannot read {}: {}", r.name(), e.getMessage());
            watched.recordCheck(r.name(), Optional.empty(), Optional.of(readError(r.name(), e)));
            return false;
        }
        if (head.isEmpty()) {
            watched.recordCheck(
                    r.name(), Optional.empty(), Optional.of("The default branch has no commits"));
            return false;
        }
        // Queue first, then remember the commit: if queueing fails, the next check finds it
        // again. A commit queued twice is dropped as a repeat.
        boolean queued = !head.equals(r.lastHead()) && queue.enqueue(push(r.name(), head.get()));
        assert head.equals(r.lastHead()) || queue.knows(push(r.name(), head.get()))
                : "A commit of " + r.name() + " would be recorded as seen without being queued";
        watched.recordCheck(r.name(), head, Optional.empty());
        boolean codeChecked =
                codeScans.get(r.name()).map(s -> s.head().equals(head.get())).orElse(false);
        if (!codeChecked) {
            code.ifPresent(f -> f.request(r.name(), branch, head.get()));
        }
        return queued;
    }

    private TelemetryRecord push(String repo, String sha) {
        return new TelemetryRecord(
                "push-" + sha, EventType.PUSH, repo, Map.of("sha", sha), clock.instant());
    }

    static String readError(String repo, RuntimeException e) {
        if (e instanceof RateLimitedException) {
            return "GitHub's rate limit was reached; SupplyGuard will try again later";
        }
        if (String.valueOf(e.getMessage()).contains("status 401")) {
            return "GitHub refused the token in SUPPLYGUARD_GITHUB_TOKEN: it is wrong or has"
                    + " expired. Make a new one and restart SupplyGuard.";
        }
        return "SupplyGuard cannot open "
                + repo
                + " on GitHub. Check the name, and that your token may read it.";
    }

    /**
     * What connecting a repository found.
     *
     * @param repo owner/name
     * @param defaultBranch its default branch
     * @param manifests the dependency files found at the top of the repository
     * @param test how its tests will run, if known
     * @param queued whether a first scan was queued
     */
    public record Connected(
            String repo,
            String defaultBranch,
            List<String> manifests,
            Optional<AppConfig.TestSettings> test,
            boolean queued) {
        /**
         * Validates and copies.
         *
         * @param repo owner/name
         * @param defaultBranch its default branch
         * @param manifests the dependency files found
         * @param test how its tests will run
         * @param queued whether a first scan was queued
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures manifests cannot be modified
         */
        public Connected {
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(defaultBranch, "defaultBranch");
            manifests = List.copyOf(manifests);
            Objects.requireNonNull(test, "test");
        }
    }

    /** The dependency files SupplyGuard reads, at the top of a repository. */
    public static final List<String> MANIFESTS =
            List.of("requirements.txt", "package.json", "package-lock.json");

    /**
     * Starts watching a repository and queues its first scan (FR-23, UC-6). It checks first that
     * the token can read the repository and that it has a dependency file SupplyGuard reads. When
     * no test settings are given, the usual ones for the repository's language are used.
     *
     * @param repo owner/name, as typed by the user
     * @param test how its tests run, or empty to use the usual ones
     * @return what was found
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException with a message for the user, if the name is invalid, the
     *     repository is already watched or cannot be read, or it has no dependency file
     * @throws ServiceException if GitHub's rate limit was reached
     * @requires true
     * @ensures on success the repository is watched and a first scan is queued; on failure nothing
     *     is stored
     */
    public Connected connect(String repo, Optional<AppConfig.TestSettings> test) {
        Objects.requireNonNull(test, "test");
        Checks.repository(repo);
        if (watched.contains(repo)) {
            throw new IllegalArgumentException(repo + " is already watched");
        }
        String branch;
        List<String> files;
        try {
            branch = github.defaultBranch(repo);
            files = github.listFiles(repo, branch);
        } catch (RateLimitedException e) {
            throw new ServiceException(readError(repo, e), e);
        } catch (ServiceException e) {
            throw new IllegalArgumentException(readError(repo, e), e);
        }
        List<String> found = MANIFESTS.stream().filter(files::contains).toList();
        if (found.isEmpty()) {
            throw new IllegalArgumentException(
                    "There is no requirements.txt or package.json at the top of "
                            + repo
                            + ". SupplyGuard reads Python and npm projects only.");
        }
        Optional<AppConfig.TestSettings> settings =
                test.isPresent() ? test : Optional.of(usualTests(found));
        if (!watched.add(repo, settings)) {
            throw new IllegalArgumentException(repo + " is already watched");
        }
        boolean queued = check(watched.get(repo).orElseThrow());
        LOG.info("Connected {} ({})", repo, String.join(", ", found));
        return new Connected(repo, branch, found, settings, queued);
    }

    private static AppConfig.TestSettings usualTests(List<String> manifests) {
        return manifests.contains("requirements.txt")
                ? DockerTestRunner.defaults(Ecosystem.PYPI)
                : new AppConfig.TestSettings(
                        DockerTestRunner.NODE_IMAGE, "npm ci --ignore-scripts", "npm test");
    }

    /**
     * Queues a fresh scan of a watched repository's default branch now, even if its latest commit
     * was already scanned.
     *
     * @param repo owner/name
     * @return true if a scan was queued
     * @throws IllegalArgumentException with a message for the user, if the name is invalid, the
     *     repository is not watched or cannot be read
     * @throws ServiceException if GitHub's rate limit was reached
     * @requires repo is not null
     * @ensures on success one new event for repo is queued, and a code check unless one is running
     */
    public boolean scanNow(String repo) {
        Checks.repository(repo);
        if (!watched.contains(repo)) {
            throw new IllegalArgumentException(repo + " is not watched");
        }
        String branch;
        Optional<String> head;
        try {
            branch = github.defaultBranch(repo);
            head = github.branchHead(repo, branch);
        } catch (RateLimitedException e) {
            throw new ServiceException(readError(repo, e), e);
        } catch (ServiceException e) {
            throw new IllegalArgumentException(readError(repo, e), e);
        }
        if (head.isEmpty()) {
            throw new IllegalArgumentException("The default branch of " + repo + " has no commits");
        }
        // A push of the same commit would be dropped as a repeat, so a manual scan is queued the
        // way advisory news is: analyse the default branch again.
        Instant now = clock.instant();
        String id = "scan-" + repo + "-" + now.toEpochMilli();
        TelemetryRecord scan =
                new TelemetryRecord(id, EventType.ADVISORY, repo, Map.of("advisory", id), now);
        boolean queued = queue.enqueue(scan);
        assert queue.knows(scan) : "A scan of " + repo + " would be recorded without being queued";
        watched.recordCheck(repo, head, Optional.empty());
        code.ifPresent(f -> f.request(repo, branch, head.get()));
        return queued;
    }

    /**
     * Stops watching a repository connected from the dashboard. Its findings and history stay.
     *
     * @param repo owner/name
     * @return true if it was removed; false if it is not watched or is listed in the configuration
     *     file
     * @throws IllegalArgumentException if the name is invalid
     * @requires repo is not null
     * @ensures a dashboard repository named repo is no longer checked
     */
    public boolean disconnect(String repo) {
        return watched.remove(repo);
    }

    /**
     * Tells whether a repository is watched; any text is accepted.
     *
     * @param repo possibly owner/name
     * @return true if it is watched
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean watches(String repo) {
        return watched.contains(repo);
    }

    /**
     * Polls the advisory feed once and queues each repository when there is news.
     *
     * @return what happened
     * @requires no other thread polls at the same time
     * @ensures the watermark moved only if the news was queued
     */
    public FeedPollerAgent.PollResult pollFeed() {
        return poller.pollOnce();
    }

    /**
     * Makes due reports, then delivers due messages.
     *
     * @return the report dates made
     * @requires true
     * @ensures a failed delivery stays in the outbox for a later tick
     */
    public List<LocalDate> tick() {
        List<LocalDate> made = new ArrayList<>();
        try {
            made.addAll(reports.runDue());
        } catch (RuntimeException e) {
            LOG.error("Daily report failed: {}", e.getMessage());
        }
        dispatcher.deliverDue();
        return List.copyOf(made);
    }

    /**
     * Tries to activate new policy text (UC-5).
     *
     * @param text the policy
     * @return whether it was activated, and the errors if not
     * @requires true
     * @ensures the old policy stays active if the new one has errors
     */
    public PolicyHolder.ReloadResult reloadPolicy(String text) {
        return policies.reload(text);
    }

    /**
     * Waits until all queued work is done.
     *
     * @param timeout the longest wait
     * @return true if idle in time
     * @throws InterruptedException if interrupted
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        return engine.awaitIdle(timeout);
    }

    /** Waits until queued code checks are done; for tests. */
    boolean awaitCodeChecks(Duration timeout) throws InterruptedException {
        return code.isEmpty() || code.get().awaitIdle(timeout);
    }

    /**
     * Stops the workers; unfinished events stay queued for the next run.
     *
     * @requires true
     * @ensures no worker runs after return, unless one ignored a ten-second wait
     */
    @Override
    public void close() {
        code.ifPresent(CodeScanFlow::close);
        try {
            if (!engine.shutdown(Duration.ofSeconds(10))) {
                LOG.warn("Workers did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
