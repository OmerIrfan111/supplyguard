package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.AppConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/**
 * T7.9 against a real Docker daemon. Runs only when SUPPLYGUARD_DOCKER_TESTS=1, because CI's
 * Windows runners cannot run Linux containers. Partitions: test reads the environment and calls the
 * network; test never ends.
 */
@Tag("docker")
@EnabledIfEnvironmentVariable(named = "SUPPLYGUARD_DOCKER_TESTS", matches = "1")
class DockerSandboxIT {
    private static final String IMAGE = "alpine:3.20";
    @TempDir Path dir;

    @Test
    void t79_noSecretsAndNoNetworkInTheTestStep() {
        String probe =
                "if env | grep -q SUPPLYGUARD; then echo SECRET-SEEN; exit 3; fi; "
                        + "if wget -q -T 3 -O /dev/null http://example.com; then echo NETWORK-OPEN; exit 4; fi; "
                        + "echo isolated";
        TestResult r =
                new DockerTestRunner(
                                new SystemProcesses(), Duration.ofMinutes(3), Duration.ofMinutes(1))
                        .run(dir, new AppConfig.TestSettings(IMAGE, "true", probe));
        assertTrue(r.passed(), r.output());
        assertTrue(r.output().contains("isolated"), r.output());
    }

    @Test
    void t79_timeLimitStopsAndRemovesTheContainer() {
        TestResult r =
                new DockerTestRunner(
                                new SystemProcesses(), Duration.ofMinutes(3), Duration.ofSeconds(5))
                        .run(dir, new AppConfig.TestSettings(IMAGE, "true", "sleep 600"));
        assertTrue(r.timedOut());
        assertFalse(r.passed());
        Processes.Result ps =
                new SystemProcesses()
                        .run(
                                List.of(
                                        "docker",
                                        "ps",
                                        "--filter",
                                        "name=supplyguard-",
                                        "--format",
                                        "{{.Names}}"),
                                dir,
                                Map.of(),
                                Duration.ofSeconds(30));
        assertEquals("", ps.output().strip());
    }
}
