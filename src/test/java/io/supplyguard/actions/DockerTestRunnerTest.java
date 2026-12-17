package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.AppConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T7.9, NFR-3. The runner is checked through the exact commands it would give Docker. Partitions.
 * step: install, test; result: pass, fail, install fails, time limit; environment: host secrets
 * present.
 */
@Tag("whitebox")
class DockerTestRunnerTest {
    @TempDir Path dir;
    private static final AppConfig.TestSettings SETTINGS =
            new AppConfig.TestSettings(
                    "node:22-alpine", "npm install --ignore-scripts", "npm test");

    /** Records commands and replays results. */
    static final class FakeProcesses implements Processes {
        final List<List<String>> commands = new ArrayList<>();
        final List<Map<String, String>> envs = new ArrayList<>();
        final List<Result> results;

        FakeProcesses(Result... results) {
            this.results = new ArrayList<>(List.of(results));
        }

        @Override
        public Result run(
                List<String> command, Path workDir, Map<String, String> env, Duration timeout) {
            commands.add(command);
            envs.add(env);
            return results.isEmpty() ? new Result(0, false, "") : results.remove(0);
        }
    }

    @Test
    void t79_testsRunWithoutNetworkSecretsOrPrivileges() {
        FakeProcesses p =
                new FakeProcesses(
                        new Processes.Result(0, false, "installed"),
                        new Processes.Result(0, false, "ok"));
        TestResult r =
                new DockerTestRunner(p, Duration.ofMinutes(5), Duration.ofMinutes(10))
                        .run(dir, SETTINGS);
        assertTrue(r.passed());
        assertEquals(2, p.commands.size());
        List<String> install = p.commands.get(0);
        List<String> test = p.commands.get(1);
        for (List<String> c : List.of(install, test)) {
            assertEquals("docker", c.get(0));
            assertTrue(c.contains("--rm"));
            assertTrue(c.contains("--cap-drop=ALL"));
            assertTrue(c.contains("--security-opt=no-new-privileges"));
            assertTrue(c.stream().anyMatch(a -> a.startsWith("--memory=")));
            assertTrue(c.stream().anyMatch(a -> a.startsWith("--pids-limit=")));
            assertFalse(
                    c.stream().anyMatch(a -> a.equals("-e") || a.startsWith("--env")),
                    c.toString());
            assertTrue(c.contains("node:22-alpine"));
        }
        assertTrue(test.contains("--network=none"));
        assertFalse(install.contains("--network=none"));
        assertEquals("npm test", test.get(test.size() - 1));
        assertTrue(p.envs.stream().allMatch(Map::isEmpty));
    }

    @Test
    void t79_timeLimitKillsTheContainer() {
        FakeProcesses p =
                new FakeProcesses(
                        new Processes.Result(0, false, ""),
                        new Processes.Result(124, true, "hung"));
        TestResult r =
                new DockerTestRunner(p, Duration.ofMinutes(5), Duration.ofSeconds(30))
                        .run(dir, SETTINGS);
        assertFalse(r.passed());
        assertTrue(r.timedOut());
        List<String> kill = p.commands.get(2);
        assertEquals(List.of("docker", "kill"), kill.subList(0, 2));
        String name =
                p.commands.get(1).stream()
                        .filter(a -> a.startsWith("--name="))
                        .findFirst()
                        .orElseThrow();
        assertEquals(name.substring("--name=".length()), kill.get(2));
    }

    @Test
    void t79_failedInstallSkipsTheTests() {
        FakeProcesses p = new FakeProcesses(new Processes.Result(1, false, "no such package"));
        TestResult r =
                new DockerTestRunner(p, Duration.ofMinutes(5), Duration.ofMinutes(5))
                        .run(dir, SETTINGS);
        assertFalse(r.passed());
        assertEquals(1, p.commands.size());
        assertTrue(r.output().contains("install failed"));
    }

    @Test
    void defaultsDisableInstallScripts() {
        assertTrue(
                DockerTestRunner.defaults(io.supplyguard.core.Ecosystem.NPM)
                        .install()
                        .contains("--ignore-scripts"));
        assertTrue(
                DockerTestRunner.defaults(io.supplyguard.core.Ecosystem.PYPI)
                        .install()
                        .contains("--only-binary=:all:"));
    }

    @Test
    void nfr3_defaultImagesArePinnedByDigest() {
        for (String image :
                List.of(
                        DockerTestRunner.PYTHON_IMAGE,
                        DockerTestRunner.NODE_IMAGE,
                        DockerTestRunner.NODE_ALPINE_IMAGE)) {
            assertTrue(image.matches("[a-z]+:[0-9a-z.-]+@sha256:[0-9a-f]{64}"), image);
        }
    }
}
