package io.supplyguard.cli;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.Redactor;
import io.supplyguard.core.Secrets;
import io.supplyguard.policy.ParseResult;
import io.supplyguard.policy.Policy;
import io.supplyguard.policy.PolicyCompiler;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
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
