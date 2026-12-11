package io.supplyguard.app;

import io.supplyguard.actions.Checkout;
import io.supplyguard.actions.FixPrFlow;
import io.supplyguard.actions.GitHubActionAdapter;
import io.supplyguard.actions.TestRunner;
import io.supplyguard.actions.VersionChooser;
import io.supplyguard.adt.RepoGrid;
import io.supplyguard.agent.CommandExecutor;
import io.supplyguard.agent.Engine;
import io.supplyguard.agent.EventProcessor;
import io.supplyguard.agent.RepositoryAnalyzer;
import io.supplyguard.analyzer.AdvisoryCache;
import io.supplyguard.analyzer.AdvisorySource;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.EventType;
import io.supplyguard.core.Finding;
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
import io.supplyguard.store.Database;
import io.supplyguard.store.EventQueue;
import io.supplyguard.store.Outbox;
import io.supplyguard.store.PolicyVersions;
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
import java.util.stream.Collectors;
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
     */
    public record Parts(
            GitHubClient github,
            AdvisorySource advisories,
            Optional<LlmClient> model,
            Checkout checkout,
            TestRunner tests,
            Map<Channel, Notifier> deliverers,
            Path reportsDir) {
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

    private Service(
            AppConfig config, Database db, Parts parts, Clock clock, PolicyHolder policies) {
        this.config = config;
        this.github = parts.github();
        this.clock = clock;
        this.policies = policies;
        this.queue = new EventQueue(db);
        Outbox outbox = new Outbox(db);
        Notifier notifier = new OutboxNotifier(outbox);
        Map<String, Optional<AppConfig.TestSettings>> testSettings =
                config.repos().stream()
                        .collect(Collectors.toMap(AppConfig.Repo::name, AppConfig.Repo::test));
        FixPrFlow flow =
                new FixPrFlow(
                        github,
                        parts.checkout(),
                        parts.tests(),
                        repo -> testSettings.getOrDefault(repo, Optional.empty()));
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
        config.repos().forEach(r -> grid.register(r.name()));
        EventProcessor processor =
                new EventProcessor(
                        new RepositoryAnalyzer(github, parts.advisories(), cache, parts.model()),
                        grid,
                        policies,
                        executor);
        this.engine = new Engine(queue, processor, config.workers());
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
        for (AppConfig.Repo r : config.repos()) {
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
     *
     * @return how many repositories were queued
     * @requires true
     * @ensures a repository that cannot be read is logged and skipped
     */
    public int catchUp() {
        int n = 0;
        for (AppConfig.Repo r : config.repos()) {
            try {
                Optional<String> head = github.branchHead(r.name(), github.defaultBranch(r.name()));
                if (head.isPresent()) {
                    queue.enqueue(
                            new TelemetryRecord(
                                    "catchup-" + head.get(),
                                    EventType.PUSH,
                                    r.name(),
                                    Map.of("sha", head.get()),
                                    clock.instant()));
                    n++;
                }
            } catch (RuntimeException e) {
                LOG.warn("Cannot read {} to catch up: {}", r.name(), e.getMessage());
            }
        }
        return n;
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

    /**
     * Stops the workers; unfinished events stay queued for the next run.
     *
     * @requires true
     * @ensures no worker runs after return, unless one ignored a ten-second wait
     */
    @Override
    public void close() {
        try {
            if (!engine.shutdown(Duration.ofSeconds(10))) {
                LOG.warn("Workers did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
