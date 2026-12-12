package io.supplyguard.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Settings read from {@code config.yaml}. Immutable. Secrets are never part of it.
 *
 * @param repos monitored repositories
 * @param pollIntervalMinutes minutes between feed polls
 * @param workers number of worker threads
 * @param llm language model settings
 * @param report daily report settings
 * @param alerts where alerts go
 * @param policyFile path of the policy file
 * @param simulator live data simulator settings
 */
public record AppConfig(
        List<Repo> repos,
        int pollIntervalMinutes,
        int workers,
        Llm llm,
        Report report,
        Alerts alerts,
        String policyFile,
        Simulator simulator) {

    /**
     * One monitored repository.
     *
     * @param name owner and repository name joined by a slash
     * @param test how to run its tests, if configured
     */
    public record Repo(String name, Optional<TestSettings> test) {}

    /**
     * How to test a repository.
     *
     * @param image container image
     * @param install command that installs dependencies
     * @param run command that runs the tests
     */
    public record TestSettings(String image, String install, String run) {}

    /**
     * Language model settings.
     *
     * @param provider gemini, ollama or mock
     * @param model model identifier; may be empty until the model is used
     * @param dailyBudget most calls per day
     * @param timeoutSeconds longest wait for one call
     * @param fallback provider used when the first one fails; may be empty
     */
    public record Llm(
            String provider, String model, int dailyBudget, int timeoutSeconds, String fallback) {}

    /**
     * Daily report settings.
     *
     * @param time local time of day
     * @param timezone zone of that time
     * @param channels github and/or slack
     */
    public record Report(LocalTime time, ZoneId timezone, List<String> channels) {
        /**
         * Copies the channel list.
         *
         * @param time local time of day
         * @param timezone zone of that time
         * @param channels github and/or slack
         * @requires no argument is null
         * @ensures channels() cannot be modified
         */
        public Report {
            channels = List.copyOf(channels);
        }
    }

    /**
     * Where alerts go.
     *
     * @param repo private repository that receives alert issues; may be empty
     * @param mention users to mention
     */
    public record Alerts(String repo, List<String> mention) {
        /**
         * Copies the mention list.
         *
         * @param repo private repository that receives alert issues
         * @param mention users to mention
         * @requires no argument is null
         * @ensures mention() cannot be modified
         */
        public Alerts {
            mention = List.copyOf(mention);
        }
    }

    /**
     * Live data simulator settings.
     *
     * @param enabled whether simulated records replace real services
     * @param seed makes the stream repeatable
     * @param recordsPerSecond stream rate
     */
    public record Simulator(boolean enabled, long seed, int recordsPerSecond) {}

    /**
     * Copies the repository list.
     *
     * @param repos monitored repositories
     * @param pollIntervalMinutes minutes between feed polls
     * @param workers number of worker threads
     * @param llm language model settings
     * @param report daily report settings
     * @param alerts where alerts go
     * @param policyFile path of the policy file
     * @param simulator live data simulator settings
     * @requires no argument is null
     * @ensures repos() cannot be modified
     */
    public AppConfig {
        repos = List.copyOf(repos);
    }

    /**
     * Reads settings from YAML text. Absent settings take their documented defaults.
     *
     * @param yaml the document
     * @return the validated settings
     * @throws ConfigException if the document is not a mapping, has an unknown top-level key, has
     *     an invalid value, or lists no repository while the simulator is off
     * @requires yaml is not null
     * @ensures every number in the result is within its allowed range
     */
    public static AppConfig parse(String yaml) {
        return ConfigReader.read(yaml);
    }

    /**
     * Reads settings from a file.
     *
     * @param file UTF-8 YAML file
     * @return the validated settings
     * @throws ConfigException if the file cannot be read or {@link #parse} rejects it
     * @requires file is not null
     * @ensures the file is not modified
     */
    public static AppConfig load(Path file) {
        try {
            return parse(Files.readString(file));
        } catch (IOException e) {
            throw new ConfigException("Cannot read configuration file " + file);
        }
    }

    /**
     * The settings used when there is no configuration file: no repositories (they are connected
     * from the dashboard), no language model, alerts as GitHub issues once an alert repository is
     * set, and the default policy.
     *
     * @return the default settings
     * @requires true
     * @ensures the result needs only the GitHub token
     */
    public static AppConfig defaults() {
        return parse("llm: {provider: none}\nreport: {channels: [github]}\n");
    }

    /**
     * Lists the secrets these settings need at start.
     *
     * @return variable names; empty when the simulator is on, because it uses only mocks
     * @requires true
     * @ensures nothing is mutated
     */
    public Set<String> requiredVariables() {
        if (simulator.enabled()) {
            return Set.of();
        }
        Set<String> names = new LinkedHashSet<>();
        names.add(Secrets.GITHUB_TOKEN);
        if (llm.provider().equals("gemini")) {
            names.add(Secrets.GEMINI_API_KEY);
        }
        if (report.channels().contains("slack")) {
            names.add(Secrets.SLACK_WEBHOOK_URL);
        }
        return Set.copyOf(names);
    }
}
