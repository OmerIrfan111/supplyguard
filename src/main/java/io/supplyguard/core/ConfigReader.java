package io.supplyguard.core;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Turns YAML text into validated settings. Stateless and therefore thread-safe. */
final class ConfigReader {
    private static final Pattern REPO_NAME = Pattern.compile("[A-Za-z0-9-]+/[A-Za-z0-9._-]+");
    private static final Set<String> TOP_KEYS =
            Set.of(
                    "repos",
                    "poll_interval_minutes",
                    "workers",
                    "llm",
                    "report",
                    "alerts",
                    "policy_file",
                    "simulator");
    private static final Set<String> PROVIDERS = Set.of("gemini", "ollama", "mock");
    private static final Set<String> CHANNELS = Set.of("github", "slack");

    private ConfigReader() {}

    static AppConfig read(String yaml) {
        JsonNode root = tree(yaml);
        root.fieldNames()
                .forEachRemaining(
                        key -> {
                            if (!TOP_KEYS.contains(key)) {
                                throw new ConfigException("Unknown setting: " + key);
                            }
                        });
        AppConfig.Simulator simulator = simulator(root.path("simulator"));
        List<AppConfig.Repo> repos = repos(root.path("repos"));
        if (repos.isEmpty() && !simulator.enabled()) {
            throw new ConfigException("List at least one repository under repos");
        }
        return new AppConfig(
                repos,
                number(root, "poll_interval_minutes", 15, 1),
                number(root, "workers", 4, 1),
                llm(root.path("llm")),
                report(root.path("report")),
                new AppConfig.Alerts(
                        text(root.path("alerts"), "repo", ""),
                        texts(root.path("alerts"), "mention", List.of())),
                text(root, "policy_file", "policies/default.policy"),
                simulator);
    }

    private static JsonNode tree(String yaml) {
        JsonNode root;
        try {
            root = new YAMLMapper().readTree(yaml);
        } catch (JsonProcessingException e) {
            throw new ConfigException("Not valid YAML: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            throw new ConfigException("The configuration must be a mapping of settings");
        }
        return root;
    }

    private static List<AppConfig.Repo> repos(JsonNode node) {
        List<AppConfig.Repo> repos = new ArrayList<>();
        for (JsonNode entry : node) {
            String name = text(entry, "name", "");
            if (!REPO_NAME.matcher(name).matches()) {
                throw new ConfigException("Repository name must look like owner/name: " + name);
            }
            JsonNode test = entry.path("test");
            Optional<AppConfig.TestSettings> settings =
                    test.isObject()
                            ? Optional.of(
                                    new AppConfig.TestSettings(
                                            text(test, "image", ""),
                                            text(test, "install", ""),
                                            text(test, "run", "")))
                            : Optional.empty();
            repos.add(new AppConfig.Repo(name, settings));
        }
        return repos;
    }

    private static AppConfig.Llm llm(JsonNode node) {
        String provider = text(node, "provider", "gemini");
        if (!PROVIDERS.contains(provider)) {
            throw new ConfigException("llm.provider must be gemini, ollama or mock");
        }
        return new AppConfig.Llm(
                provider,
                text(node, "model", ""),
                number(node, "daily_budget", 20, 0),
                number(node, "timeout_seconds", 30, 1),
                text(node, "fallback", "ollama"));
    }

    private static AppConfig.Report report(JsonNode node) {
        List<String> channels = texts(node, "channels", List.of("github", "slack"));
        if (!CHANNELS.containsAll(channels)) {
            throw new ConfigException("report.channels may only contain github and slack");
        }
        try {
            return new AppConfig.Report(
                    LocalTime.parse(text(node, "time", "09:00")),
                    ZoneId.of(text(node, "timezone", "Asia/Karachi")),
                    channels);
        } catch (DateTimeException e) {
            throw new ConfigException("Invalid report time or timezone: " + e.getMessage());
        }
    }

    private static AppConfig.Simulator simulator(JsonNode node) {
        return new AppConfig.Simulator(
                node.path("enabled").asBoolean(false),
                node.path("seed").asLong(42),
                number(node, "records_per_second", 5, 1));
    }

    private static int number(JsonNode parent, String key, int fallback, int minimum) {
        JsonNode node = parent.path(key);
        if (node.isMissingNode()) {
            return fallback;
        }
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < minimum) {
            throw new ConfigException(key + " must be a whole number of at least " + minimum);
        }
        return node.intValue();
    }

    private static String text(JsonNode parent, String key, String fallback) {
        JsonNode node = parent.path(key);
        return node.isMissingNode() ? fallback : node.asText();
    }

    private static List<String> texts(JsonNode parent, String key, List<String> fallback) {
        JsonNode node = parent.path(key);
        if (node.isMissingNode()) {
            return fallback;
        }
        List<String> values = new ArrayList<>();
        node.forEach(item -> values.add(item.asText()));
        return values;
    }
}
