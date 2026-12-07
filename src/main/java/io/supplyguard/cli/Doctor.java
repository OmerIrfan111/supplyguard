package io.supplyguard.cli;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class Doctor {
    public enum Status {
        OK,
        WARN,
        FAIL
    }

    public record Check(String name, Status status, String detail) {}

    public Doctor(CommandRunner runner, Map<String, String> env, int javaVersion) {}

    public List<Check> check(Path config) {
        throw new UnsupportedOperationException();
    }
}
