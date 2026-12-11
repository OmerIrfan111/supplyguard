package io.supplyguard.cli;

import io.supplyguard.agent.ConsoleAdapter;
import io.supplyguard.core.AppConfig;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.Redactor;
import io.supplyguard.core.Secrets;
import io.supplyguard.core.TelemetryRecord;
import io.supplyguard.policy.ParseResult;
import io.supplyguard.policy.Policy;
import io.supplyguard.policy.PolicyCompiler;
import io.supplyguard.policy.PolicyHolder;
import io.supplyguard.sim.SimulatedWorld;
import io.supplyguard.sim.Simulation;
import io.supplyguard.sim.TelemetrySimulator;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import io.supplyguard.store.PolicyVersions;
import io.supplyguard.web.DashboardServer;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** Command line entry point. */
public final class Main {
    private static final int USAGE_ERROR = 2;

    private Main() {}

    /**
     * Runs SupplyGuard and exits the process.
     *
     * @param args command line arguments
     * @requires args is not null
     * @ensures the process exits with the status of {@link #execute}
     */
    public static void main(String[] args) {
        PrintWriter out = new PrintWriter(System.out, true, Charset.defaultCharset());
        PrintWriter err = new PrintWriter(System.err, true, Charset.defaultCharset());
        System.exit(execute(args, System.getenv(), out, err, new ProcessRunner()));
    }

    /**
     * Runs one command.
     *
     * @param args command line arguments
     * @param env environment variables by name
     * @param out receives normal output
     * @param err receives error messages
     * @param runner used to probe external tools
     * @return 0 on success, 1 if doctor found a failure or a policy is invalid, 2 on a usage or
     *     configuration error
     * @requires no argument is null
     * @ensures no secret value of env is written to out or err
     */
    public static int execute(
            String[] args,
            Map<String, String> env,
            PrintWriter out,
            PrintWriter err,
            CommandRunner runner) {
        CommandLine line = new CommandLine(new Root());
        line.addSubcommand(new RunCommand(env, out));
        line.addSubcommand(new DoctorCommand(env, out, runner));
        line.addSubcommand(new SimulateCommand(out, err));
        line.addSubcommand(new DashboardCommand(out, err));
        line.addSubcommand(
                new CommandLine(new PolicyCommand()).addSubcommand(new ValidateCommand(out, err)));
        line.setOut(out);
        line.setErr(err);
        line.setExecutionExceptionHandler(
                (exception, command, parsed) -> {
                    String message =
                            exception instanceof ConfigException
                                    ? exception.getMessage()
                                    : exception.toString();
                    err.println(Redactor.fromEnvironment(env).redact(message));
                    return USAGE_ERROR;
                });
        return line.execute(args);
    }

    @Command(name = "supplyguard", description = "Supply-chain security agent.")
    private static final class Root implements Runnable {
        @Spec private CommandSpec spec;

        @Override
        public void run() {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
    }

    @Command(name = "run", description = "Check settings and start the service.")
    private static final class RunCommand implements Callable<Integer> {
        private final Map<String, String> env;
        private final PrintWriter out;

        @Option(names = "--config", description = "Configuration file.")
        private Path config = Path.of("config.yaml");

        RunCommand(Map<String, String> env, PrintWriter out) {
            this.env = Map.copyOf(env);
            this.out = out;
        }

        @Override
        public Integer call() {
            AppConfig settings = AppConfig.load(config);
            Secrets.load(env, settings.requiredVariables());
            out.println("Settings are valid. The processing pipeline arrives in phase 5.");
            return 0;
        }
    }

    @Command(name = "policy", description = "Work with policy files.")
    private static final class PolicyCommand implements Runnable {
        @Spec private CommandSpec spec;

        @Override
        public void run() {
            spec.commandLine().usage(spec.commandLine().getOut());
        }
    }

    @Command(name = "validate", description = "Check a policy file and list every error.")
    private static final class ValidateCommand implements Callable<Integer> {
        private final PrintWriter out;
        private final PrintWriter err;

        @Parameters(index = "0", description = "The policy file.")
        private Path file;

        ValidateCommand(PrintWriter out, PrintWriter err) {
            this.out = out;
            this.err = err;
        }

        @Override
        public Integer call() {
            String text;
            try {
                text = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                err.println("Cannot read " + file + ": " + e.getClass().getSimpleName());
                return USAGE_ERROR;
            }
            ParseResult result = PolicyCompiler.compile(text);
            if (result.policy().isPresent()) {
                Policy policy = result.policy().get();
                out.printf(
                        "OK %s: %d rules, hash %s%n",
                        file, policy.rules().size(), policy.hash().substring(0, 12));
                return 0;
            }
            result.errors().forEach(e -> out.println(file + ":" + e));
            return 1;
        }
    }

    @Command(
            name = "simulate",
            description =
                    "Run the whole pipeline offline on simulated events and print each action.")
    private static final class SimulateCommand implements Callable<Integer> {
        private final PrintWriter out;
        private final PrintWriter err;

        @Option(names = "--seed", description = "Decides the event stream (default 42).")
        private long seed = 42;

        @Option(names = "--events", description = "How many events (default 200).")
        private int events = 200;

        @Option(names = "--workers", description = "Worker threads (default 4).")
        private int workers = 4;

        @Option(names = "--db", description = "Database file (default data/simulator.db).")
        private Path db = Path.of("data", "simulator.db");

        @Option(names = "--policy", description = "Policy file (default policies/default.policy).")
        private Path policy = Path.of("policies", "default.policy");

        @Option(
                names = "--rate",
                description = "Events per second, so a run can be watched (default 0: no limit).")
        private int rate;

        @Option(
                names = "--dashboard",
                description = "Serve the dashboard on this local port during and after the run.")
        private Integer dashboardPort;

        SimulateCommand(PrintWriter out, PrintWriter err) {
            this.out = out;
            this.err = err;
        }

        @Override
        public Integer call() throws IOException, InterruptedException {
            if (events < 0 || workers < 1 || workers > 64 || rate < 0 || rate > 10_000) {
                err.println(
                        "--events must not be negative, --workers must be from 1 to 64"
                                + " and --rate from 0 to 10000");
                return USAGE_ERROR;
            }
            String text;
            try {
                text = Files.readString(policy, StandardCharsets.UTF_8);
            } catch (IOException e) {
                err.println("Cannot read " + policy + ": " + e.getClass().getSimpleName());
                return USAGE_ERROR;
            }
            Path parent = db.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (Database database = Database.open(db, Clock.systemUTC())) {
                PolicyHolder holder = new PolicyHolder(new PolicyVersions(database));
                PolicyHolder.ReloadResult loaded = holder.reload(text);
                if (!loaded.activated()) {
                    loaded.errors().forEach(e -> err.println(policy + ":" + e));
                    return 1;
                }
                SimulatedWorld world = SimulatedWorld.demo();
                DashboardServer dashboard =
                        dashboardPort == null ? null : startDashboard(database, dashboardPort, out);
                Simulation sim =
                        new Simulation(database, world, holder, new ConsoleAdapter(out), workers);
                sim.start();
                long pauseMillis = rate == 0 ? 0 : 1000L / rate;
                for (TelemetryRecord r :
                        new TelemetrySimulator(seed, world, Instant.now()).take(events)) {
                    sim.submit(r);
                    if (pauseMillis > 0) {
                        Thread.sleep(pauseMillis);
                    }
                }
                boolean idle = sim.awaitIdle(Duration.ofMinutes(5));
                sim.shutdown(Duration.ofSeconds(30));
                Map<String, Long> outcomes = new TreeMap<>();
                for (AuditRecord row : new AuditStore(database).list(Integer.MAX_VALUE)) {
                    outcomes.merge(row.action() + " " + row.outcome(), 1L, Long::sum);
                }
                out.printf(
                        "%nEvents: %d new, %d repeated deliveries dropped%s%n",
                        sim.accepted(), sim.duplicates(), idle ? "" : " (timed out)");
                outcomes.forEach((k, v) -> out.printf("  %-24s %d%n", k, v));
                for (String repo : world.repos()) {
                    out.printf(
                            "  %-16s open findings: %d%n",
                            repo, sim.snapshot(repo).openFindings().size());
                }
                out.println("Audit and queue are in " + db);
                if (dashboard != null) {
                    out.println("The run is over; the dashboard stays open. Press Ctrl+C to stop.");
                    out.flush();
                    waitForever(dashboard);
                }
                return idle ? 0 : 1;
            }
        }
    }

    @Command(name = "dashboard", description = "Serve the read-only dashboard for a database.")
    private static final class DashboardCommand implements Callable<Integer> {
        private final PrintWriter out;
        private final PrintWriter err;

        @Option(names = "--db", description = "Database file (default data/simulator.db).")
        private Path db = Path.of("data", "simulator.db");

        @Option(names = "--port", description = "Local port (default 8080).")
        private int port = 8080;

        DashboardCommand(PrintWriter out, PrintWriter err) {
            this.out = out;
            this.err = err;
        }

        @Override
        public Integer call() throws InterruptedException {
            if (!Files.isRegularFile(db)) {
                err.println("No database at " + db + "; run 'simulate' first or pass --db");
                return USAGE_ERROR;
            }
            try (Database database = Database.open(db, Clock.systemUTC())) {
                DashboardServer server = startDashboard(database, port, out);
                out.println("Press Ctrl+C to stop.");
                out.flush();
                waitForever(server);
                return 0;
            }
        }
    }

    private static DashboardServer startDashboard(Database db, int port, PrintWriter out) {
        if (port < 0 || port > 65_535) {
            throw new ConfigException("--port must be from 0 to 65535");
        }
        DashboardServer server =
                DashboardServer.start(
                        db, new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        out.println("Dashboard: http://127.0.0.1:" + server.port() + "/");
        out.flush();
        return server;
    }

    private static void waitForever(DashboardServer server) throws InterruptedException {
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime()
                .addShutdownHook(
                        new Thread(
                                () -> {
                                    server.close();
                                    stop.countDown();
                                }));
        stop.await();
    }

    @Command(name = "doctor", description = "Check that this machine is ready.")
    private static final class DoctorCommand implements Callable<Integer> {
        private final Map<String, String> env;
        private final PrintWriter out;
        private final CommandRunner runner;

        @Option(names = "--config", description = "Configuration file.")
        private Path config = Path.of("config.yaml");

        DoctorCommand(Map<String, String> env, PrintWriter out, CommandRunner runner) {
            this.env = Map.copyOf(env);
            this.out = out;
            this.runner = runner;
        }

        @Override
        public Integer call() {
            List<Doctor.Check> checks =
                    new Doctor(runner, env, Runtime.version().feature()).check(config);
            checks.forEach(c -> out.printf("%-4s %-30s %s%n", c.status(), c.name(), c.detail()));
            return checks.stream().anyMatch(c -> c.status() == Doctor.Status.FAIL) ? 1 : 0;
        }
    }
}
