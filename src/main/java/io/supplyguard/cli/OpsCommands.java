package io.supplyguard.cli;

import io.supplyguard.actions.DockerTestRunner;
import io.supplyguard.actions.GitCheckout;
import io.supplyguard.actions.SystemProcesses;
import io.supplyguard.analyzer.GitHubAdvisorySource;
import io.supplyguard.app.Service;
import io.supplyguard.codescan.SemgrepScanner;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Channel;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.JdkHttpTransport;
import io.supplyguard.core.Redactor;
import io.supplyguard.core.Secrets;
import io.supplyguard.github.GitHubClient;
import io.supplyguard.github.HttpGitHubClient;
import io.supplyguard.intake.WebhookServer;
import io.supplyguard.llm.LlmClient;
import io.supplyguard.llm.LlmFactory;
import io.supplyguard.notifier.GitHubIssueNotifier;
import io.supplyguard.notifier.Notifier;
import io.supplyguard.notifier.SlackNotifier;
import io.supplyguard.report.ReportScheduler;
import io.supplyguard.store.AuditQueries;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import io.supplyguard.web.DashboardServer;
import io.supplyguard.web.RepoControl;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * The operator commands: run the service, read the audit log (FR-20, T8.7) and make a report now
 * (UC-4). Every line printed from stored data goes through the redactor first, so a secret that
 * reached a stored detail is still never shown.
 */
final class OpsCommands {
    private static final int USAGE_ERROR = 2;

    /** How often each watched repository's default branch is checked for new commits. */
    static final int REPO_CHECK_MINUTES = 2;

    private static final String DEFAULT_POLICY = "policies/default.policy";
    static final String TOKEN_HELP =
            "SupplyGuard needs a GitHub token to read your projects. Create a fine-grained token at"
                    + " https://github.com/settings/personal-access-tokens/new (repository access:"
                    + " your projects; permissions: Contents, Pull requests and Issues read and"
                    + " write), then set it in this terminal before starting. PowerShell:"
                    + " $env:SUPPLYGUARD_GITHUB_TOKEN = \"<token>\"   bash:"
                    + " export SUPPLYGUARD_GITHUB_TOKEN=<token>";

    private OpsCommands() {}

    private static Database open(Path db) {
        if (!Files.isRegularFile(db)) {
            throw new ConfigException("No database at " + db);
        }
        return Database.open(db, Clock.systemUTC());
    }

    @Command(name = "audit", description = "Read the audit log.")
    static final class AuditCommand implements Runnable {
        @Spec private CommandSpec spec;

        @Override
        public void run() {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
    }

    @Command(name = "list", description = "List the latest audit rows.")
    static final class AuditListCommand implements Callable<Integer> {
        private final Redactor redactor;
        private final PrintWriter out;

        @Option(names = "--db", description = "Database file (default data/supplyguard.db).")
        private Path db = Path.of("data", "supplyguard.db");

        @Option(names = "--repo", description = "Only this repository (owner/name).")
        private String repo;

        @Option(names = "--limit", description = "Most rows (default 50, at most 500).")
        private int limit = 50;

        AuditListCommand(Map<String, String> env, PrintWriter out) {
            this.redactor = Redactor.fromEnvironment(env);
            this.out = out;
        }

        @Override
        public Integer call() {
            try (Database database = open(db)) {
                List<AuditQueries.Row> rows =
                        new AuditQueries(database).recent(limit, Optional.ofNullable(repo), true);
                out.printf(
                        "%-6s %-20s %-16s %-14s %-10s %-8s %s%n",
                        "ID", "TIME", "REPO", "ACTION", "OUTCOME", "RULES", "FINDING");
                for (AuditQueries.Row r : rows) {
                    out.println(
                            redactor.redact(
                                    String.format(
                                            "%-6d %-20s %-16s %-14s %-10s %-8s %s",
                                            r.id(),
                                            r.time().toString().substring(0, 19),
                                            r.repo(),
                                            r.action(),
                                            r.outcome(),
                                            r.ruleLines(),
                                            r.findingId())));
                }
                return 0;
            }
        }
    }

    @Command(
            name = "show",
            description =
                    "Show one audit row in full: input, rule, policy, proposal, action, outcome.")
    static final class AuditShowCommand implements Callable<Integer> {
        private final Redactor redactor;
        private final PrintWriter out;
        private final PrintWriter err;

        @Parameters(index = "0", description = "The row id from 'audit list'.")
        private long id;

        @Option(names = "--db", description = "Database file (default data/supplyguard.db).")
        private Path db = Path.of("data", "supplyguard.db");

        AuditShowCommand(Map<String, String> env, PrintWriter out, PrintWriter err) {
            this.redactor = Redactor.fromEnvironment(env);
            this.out = out;
            this.err = err;
        }

        @Override
        public Integer call() {
            try (Database database = open(db)) {
                Optional<AuditRecord> found = new AuditStore(database).get(id);
                if (found.isEmpty()) {
                    err.println("No audit row " + id);
                    return 1;
                }
                AuditRecord r = found.get();
                String text =
                        String.join(
                                "\n",
                                "id:          " + id,
                                "time:        " + r.time(),
                                "event:       " + r.eventId(),
                                "repository:  " + r.repo(),
                                "finding:     " + r.findingId(),
                                "input:       " + r.inputJson(),
                                "policy:      "
                                        + r.policyHash().substring(0, 12)
                                        + " ("
                                        + r.policyHash()
                                        + ")",
                                "rule lines: " + r.ruleLines(),
                                "proposal:    " + r.llmProposal().orElse("(none)"),
                                "action:      " + r.action(),
                                "outcome:     " + r.outcome(),
                                "detail:      " + r.detail());
                out.println(redactor.redact(text));
                return 0;
            }
        }
    }

    @Command(name = "report", description = "Daily reports.")
    static final class ReportCommand implements Runnable {
        @Spec private CommandSpec spec;

        @Override
        public void run() {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
    }

    @Command(name = "now", description = "Write the report for a date now, without sending it.")
    static final class ReportNowCommand implements Callable<Integer> {
        private final PrintWriter out;

        @Option(names = "--db", description = "Database file (default data/supplyguard.db).")
        private Path db = Path.of("data", "supplyguard.db");

        @Option(names = "--date", description = "The date, as YYYY-MM-DD (default yesterday).")
        private LocalDate date;

        @Option(names = "--zone", description = "Time zone of the date (default Asia/Karachi).")
        private ZoneId zone = ZoneId.of("Asia/Karachi");

        @Option(names = "--out", description = "Folder for the file (default reports).")
        private Path dir = Path.of("reports");

        ReportNowCommand(PrintWriter out) {
            this.out = out;
        }

        @Override
        public Integer call() {
            LocalDate d = date != null ? date : LocalDate.now(zone).minusDays(1);
            try (Database database = open(db)) {
                Notifier none = (c, m) -> {};
                Path file =
                        new ReportScheduler(
                                        database,
                                        none,
                                        dir,
                                        new AppConfig.Report(
                                                java.time.LocalTime.MIDNIGHT, zone, List.of()),
                                        Clock.systemUTC())
                                .writeNow(d);
                out.println("Wrote " + file);
                return 0;
            }
        }
    }

    @Command(
            name = "run",
            description =
                    "Start the service: webhook receiver, workers, feed polling, alerts and reports.")
    static final class RunCommand implements Callable<Integer> {
        private final Map<String, String> env;
        private final PrintWriter out;

        @Option(
                names = "--config",
                description =
                        "Configuration file (default config.yaml; without it, built-in defaults"
                                + " are used).")
        private Path config;

        @Option(names = "--check", description = "Only check the settings, then exit.")
        private boolean check;

        @Option(names = "--db", description = "Database file (default data/supplyguard.db).")
        private Path db = Path.of("data", "supplyguard.db");

        @Option(
                names = "--webhook-port",
                description = "Local port for GitHub webhooks (default 8081).")
        private int webhookPort = 8081;

        @Option(names = "--dashboard", description = "Also serve the dashboard on this local port.")
        private Integer dashboardPort;

        RunCommand(Map<String, String> env, PrintWriter out) {
            this.env = Map.copyOf(env);
            this.out = out;
        }

        @Override
        public Integer call() throws IOException, InterruptedException {
            AppConfig settings;
            if (config == null && Files.notExists(Path.of("config.yaml"))) {
                settings = AppConfig.defaults();
                out.println(
                        "No config.yaml in this folder, so the built-in defaults are used: no AI"
                                + " model, and projects are connected from the dashboard. Copy"
                                + " config.example.yaml to config.yaml to change them.");
            } else {
                settings = AppConfig.load(config == null ? Path.of("config.yaml") : config);
            }
            if (settings.requiredVariables().contains(Secrets.GITHUB_TOKEN)
                    && env.getOrDefault(Secrets.GITHUB_TOKEN, "").isBlank()) {
                throw new ConfigException(TOKEN_HELP);
            }
            Secrets secrets = Secrets.load(env, settings.requiredVariables());
            if (check) {
                out.println("Settings are valid.");
                return 0;
            }
            String policyText = policyText(settings.policyFile());
            Path parent = db.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Clock clock = Clock.systemUTC();
            HttpTransport http = new JdkHttpTransport(Duration.ofSeconds(30));
            String token =
                    secrets.get(Secrets.GITHUB_TOKEN)
                            .orElseThrow(() -> new ConfigException("Set " + Secrets.GITHUB_TOKEN));
            GitHubClient github = new HttpGitHubClient(http, token, clock);
            Map<Channel, Notifier> deliverers = new EnumMap<>(Channel.class);
            if (!settings.alerts().repo().isBlank()) {
                // Without an alert repository, GitHub alerts wait in the outbox until one is set.
                deliverers.put(
                        Channel.GITHUB,
                        new GitHubIssueNotifier(
                                github, settings.alerts().repo(), settings.alerts().mention()));
            }
            secrets.get(Secrets.SLACK_WEBHOOK_URL)
                    .ifPresent(
                            u ->
                                    deliverers.put(
                                            Channel.SLACK, new SlackNotifier(http, URI.create(u))));
            Optional<LlmClient> model =
                    settings.llm().provider().equals("none")
                            ? Optional.empty()
                            : Optional.of(LlmFactory.create(settings.llm(), secrets, http, clock));
            SystemProcesses processes = new SystemProcesses();
            Service.Parts parts =
                    new Service.Parts(
                            github,
                            new GitHubAdvisorySource(http, Optional.of(token), clock),
                            model,
                            new GitCheckout(
                                    processes,
                                    Optional.of(token),
                                    Files.createTempDirectory("supplyguard-ws")),
                            new DockerTestRunner(
                                    processes, Duration.ofMinutes(10), Duration.ofMinutes(10)),
                            deliverers,
                            Path.of("reports"),
                            Optional.of(
                                    new SemgrepScanner(
                                            processes,
                                            Files.createTempDirectory("supplyguard-code"),
                                            Duration.ofMinutes(10))));
            Optional<String> hookSecret = secrets.get(Secrets.WEBHOOK_SECRET);
            try (Database database = Database.open(db, clock);
                    Service service = Service.start(settings, database, policyText, parts, clock)) {
                WebhookServer hooks =
                        hookSecret.isEmpty()
                                ? null
                                : WebhookServer.start(
                                        new InetSocketAddress(
                                                InetAddress.getLoopbackAddress(), webhookPort),
                                        hookSecret.get(),
                                        service::watches,
                                        service::enqueue,
                                        clock);
                DashboardServer dashboard =
                        dashboardPort == null
                                ? null
                                : DashboardServer.start(
                                        database,
                                        new InetSocketAddress(
                                                InetAddress.getLoopbackAddress(), dashboardPort),
                                        Optional.of(
                                                control(
                                                        service,
                                                        deliverers.keySet().stream()
                                                                .map(Channel::name)
                                                                .sorted()
                                                                .toList())));
                ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
                timer.scheduleWithFixedDelay(
                        () -> guarded(service::checkRepos),
                        0,
                        REPO_CHECK_MINUTES,
                        TimeUnit.MINUTES);
                timer.scheduleWithFixedDelay(
                        () -> guarded(service::pollFeed),
                        0,
                        settings.pollIntervalMinutes(),
                        TimeUnit.MINUTES);
                timer.scheduleWithFixedDelay(() -> guarded(service::tick), 1, 1, TimeUnit.MINUTES);
                out.println(
                        "SupplyGuard is running."
                                + (dashboard == null
                                        ? ""
                                        : " Dashboard: http://127.0.0.1:" + dashboard.port() + "/")
                                + (hooks == null
                                        ? " No webhook secret is set, so new commits are found"
                                                + " by checking each repository every "
                                                + REPO_CHECK_MINUTES
                                                + " minutes."
                                        : " Webhooks: http://127.0.0.1:"
                                                + hooks.port()
                                                + "/webhook"));
                out.println("Press Ctrl+C to stop.");
                out.flush();
                CountDownLatch stop = new CountDownLatch(1);
                Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown));
                stop.await();
                timer.shutdownNow();
                if (hooks != null) {
                    hooks.close();
                }
                if (dashboard != null) {
                    dashboard.close();
                }
                return 0;
            }
        }

        private static String policyText(String file) throws IOException {
            Path path = Path.of(file);
            if (Files.exists(path)) {
                return Files.readString(path, StandardCharsets.UTF_8);
            }
            if (!file.equals(DEFAULT_POLICY)) {
                throw new ConfigException("No policy file at " + file);
            }
            try (java.io.InputStream in =
                    RunCommand.class.getResourceAsStream("/" + DEFAULT_POLICY)) {
                if (in == null) {
                    throw new ConfigException("No policy file at " + file);
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }

        private static RepoControl control(Service service, List<String> channels) {
            return new RepoControl() {
                @Override
                public List<String> alertChannels() {
                    return List.copyOf(channels);
                }

                @Override
                public Connected connect(String repo, Optional<AppConfig.TestSettings> test) {
                    Service.Connected c = service.connect(repo, test);
                    return new Connected(c.repo(), c.defaultBranch(), c.manifests(), c.queued());
                }

                @Override
                public boolean scan(String repo) {
                    return service.scanNow(repo);
                }

                @Override
                public boolean disconnect(String repo) {
                    return service.disconnect(repo);
                }
            };
        }

        private static void guarded(Runnable task) {
            try {
                task.run();
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger(RunCommand.class)
                        .error("Scheduled task failed: {}", e.getMessage());
            }
        }
    }
}
