package io.supplyguard.cli;

import java.util.List;

@FunctionalInterface
public interface CommandRunner {
    record Result(int exitCode, String output) {}

    Result run(List<String> command);
}
