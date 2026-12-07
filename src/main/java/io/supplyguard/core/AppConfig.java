package io.supplyguard.core;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

public record AppConfig(
        List<Repo> repos,
        int pollIntervalMinutes,
        int workers,
        Llm llm,
        Report report,
        Alerts alerts,
        String policyFile,
        Simulator simulator) {
    public record Repo(String name, TestSettings test) {}

    public record TestSettings(String image, String install, String run) {}

    public record Llm(
            String provider, String model, int dailyBudget, int timeoutSeconds, String fallback) {}

    public record Report(LocalTime time, ZoneId timezone, List<String> channels) {}

    public record Alerts(String repo, List<String> mention) {}

    public record Simulator(boolean enabled, long seed, int recordsPerSecond) {}

    public static AppConfig parse(String yaml) {
        throw new UnsupportedOperationException();
    }

    public static AppConfig load(Path file) {
        throw new UnsupportedOperationException();
    }

    public Set<String> requiredVariables() {
        throw new UnsupportedOperationException();
    }
}
