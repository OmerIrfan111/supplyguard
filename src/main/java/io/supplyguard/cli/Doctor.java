package io.supplyguard.cli;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ConfigException;
import io.supplyguard.core.Secrets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks that a machine has what SupplyGuard needs. Immutable and thread-safe. */
public final class Doctor {
    /** Result of one check. */
    public enum Status {
        /** Ready. */
        OK,
        /** Needed only by some features. */
        WARN,
        /** SupplyGuard cannot work. */
        FAIL
    }

    /**
     * One line of the report.
     *
     * @param name what was checked
     * @param status the result
     * @param detail what was found, or how to fix it; never a secret value
     */
    public record Check(String name, Status status, String detail) {}

    private static final int JAVA_NEEDED = 21;
    private static final int NODE_NEEDED = 22;
    private static final Pattern NODE_MAJOR = Pattern.compile("v(\\d{1,4})\\.");

    private final CommandRunner runner;
    private final Map<String, String> env;
    private final int javaVersion;

    /**
     * Creates a doctor.
     *
     * @param runner used to probe external tools
     * @param env environment variables by name
     * @param javaVersion feature version of the running Java
     * @requires runner and env are not null
     * @ensures later changes to env do not affect this object
     */
    public Doctor(CommandRunner runner, Map<String, String> env, int javaVersion) {
        this.runner = runner;
        this.env = Map.copyOf(env);
        this.javaVersion = javaVersion;
    }

    /**
     * Runs every check.
     *
     * @param config configuration file to validate; it need not exist
     * @return one entry per tool, the configuration file and each SupplyGuard variable
     * @requires config is not null
     * @ensures nothing on the machine is changed
     */
    public List<Check> check(Path config) {
        List<Check> checks = new ArrayList<>();
        checks.add(java());
        checks.add(tool("git", Status.FAIL, "Install Git", "git", "--version"));
        checks.add(tool("docker", Status.WARN, "Install Docker", "docker", "--version"));
        checks.add(tool("docker daemon", Status.WARN, "Start Docker", "docker", "info"));
        checks.add(node());
        checks.add(configuration(config));
        for (String name : Secrets.names()) {
            boolean set = !env.getOrDefault(name, "").isBlank();
            checks.add(
                    new Check(
                            name,
                            set ? Status.OK : Status.WARN,
                            set ? "set" : "Set it before using that service"));
        }
        return List.copyOf(checks);
    }

    private Check java() {
        boolean enough = javaVersion >= JAVA_NEEDED;
        return new Check(
                "java",
                enough ? Status.OK : Status.FAIL,
                "version " + javaVersion + (enough ? "" : "; install JDK " + JAVA_NEEDED));
    }

    private Check tool(String name, Status ifMissing, String fix, String... command) {
        return runner.run(List.of(command)).exitCode() == 0
                ? new Check(name, Status.OK, "found")
                : new Check(name, ifMissing, fix);
    }

    private Check node() {
        CommandRunner.Result result = runner.run(List.of("node", "--version"));
        Matcher major = NODE_MAJOR.matcher(result.output());
        if (result.exitCode() == 0
                && major.find()
                && Integer.parseInt(major.group(1)) >= NODE_NEEDED) {
            return new Check("node", Status.OK, result.output().strip());
        }
        return new Check("node", Status.WARN, "Install Node.js " + NODE_NEEDED + " or later");
    }

    private static Check configuration(Path config) {
        if (Files.notExists(config)) {
            return new Check("config", Status.WARN, "Copy config.example.yaml to " + config);
        }
        try {
            AppConfig.load(config);
            return new Check("config", Status.OK, "valid");
        } catch (ConfigException e) {
            return new Check("config", Status.FAIL, e.getMessage());
        }
    }
}
