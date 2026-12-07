package io.supplyguard.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Partitions. tool: present, absent, too old; Docker daemon: up, down; config: valid, invalid,
 * absent; variable: set, unset. Boundary values: Java 20 and 21; Node 21 and 22.
 */
@Tag("blackbox")
class DoctorTest {
    @TempDir Path dir;

    private static CommandRunner tools(String nodeVersion, boolean daemonUp) {
        return command -> {
            if (command.get(0).equals("node")) {
                return new CommandRunner.Result(0, nodeVersion);
            }
            if (command.contains("info") && !daemonUp) {
                return new CommandRunner.Result(1, "cannot connect");
            }
            return new CommandRunner.Result(0, "version 1.0");
        };
    }

    private static Doctor.Check find(List<Doctor.Check> checks, String name) {
        return checks.stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void srs24_healthyMachineHasNoFailures() throws IOException {
        Path config = Files.writeString(dir.resolve("c.yaml"), "repos:\n  - name: me/demo\n");
        List<Doctor.Check> checks = new Doctor(tools("v22.1.0", true), Map.of(), 21).check(config);
        assertTrue(checks.stream().noneMatch(c -> c.status() == Doctor.Status.FAIL));
        assertEquals(Doctor.Status.OK, find(checks, "node").status());
        assertEquals(Doctor.Status.OK, find(checks, "docker daemon").status());
    }

    @Test
    void srs24_oldJavaFailsWithAFix() {
        Doctor.Check java =
                find(
                        new Doctor(tools("v22.0.0", true), Map.of(), 20).check(dir.resolve("x")),
                        "java");
        assertEquals(Doctor.Status.FAIL, java.status());
        assertTrue(java.detail().contains("21"));
    }

    @Test
    void srs24_missingGitFails() {
        CommandRunner nothing = command -> new CommandRunner.Result(127, "not found");
        List<Doctor.Check> checks = new Doctor(nothing, Map.of(), 21).check(dir.resolve("x"));
        assertEquals(Doctor.Status.FAIL, find(checks, "git").status());
    }

    @Test
    void srs24_oldNodeAndStoppedDockerOnlyWarn() {
        List<Doctor.Check> checks =
                new Doctor(tools("v21.9.9", false), Map.of(), 21).check(dir.resolve("x"));
        assertEquals(Doctor.Status.WARN, find(checks, "node").status());
        assertEquals(Doctor.Status.WARN, find(checks, "docker daemon").status());
        assertEquals(Doctor.Status.WARN, find(checks, "config").status());
    }

    @Test
    void srs24_invalidConfigFails() throws IOException {
        Path config = Files.writeString(dir.resolve("c.yaml"), "workers: 0\n");
        List<Doctor.Check> checks = new Doctor(tools("v22.0.0", true), Map.of(), 21).check(config);
        assertEquals(Doctor.Status.FAIL, find(checks, "config").status());
    }

    @Test
    void nfr4_variablesAreReportedWithoutTheirValues() {
        Map<String, String> env = Map.of("SUPPLYGUARD_GITHUB_TOKEN", "very-secret-value");
        List<Doctor.Check> checks =
                new Doctor(tools("v22.0.0", true), env, 21).check(dir.resolve("x"));
        assertEquals(Doctor.Status.OK, find(checks, "SUPPLYGUARD_GITHUB_TOKEN").status());
        assertEquals(Doctor.Status.WARN, find(checks, "SUPPLYGUARD_WEBHOOK_SECRET").status());
        assertFalse(checks.toString().contains("very-secret-value"));
    }
}
