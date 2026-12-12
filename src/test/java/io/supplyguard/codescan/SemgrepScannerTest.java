package io.supplyguard.codescan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.actions.Processes;
import io.supplyguard.core.Severity;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-22: running Semgrep in a locked-down container and reading its results. Docker is never
 * started: a fake {@link Processes} plays it, writing the JSON Semgrep would write.
 *
 * <p>Partitions. parse: findings of each severity, a path outside the repository, a result with no
 * rule or line, more than the limit, text that is not Semgrep output. scan: results written, Docker
 * not running, Docker not installed, time limit reached.
 */
@Tag("blackbox")
class SemgrepScannerTest {
    @TempDir Path dir;

    private static String result(String rule, String path, int line, String severity) {
        return "{\"check_id\":\""
                + rule
                + "\",\"path\":\""
                + path
                + "\",\"start\":{\"line\":"
                + line
                + ",\"col\":1},\"extra\":{\"severity\":\""
                + severity
                + "\",\"message\":\"Avoid this.  It is risky.\","
                + "\"metadata\":{\"cwe\":[\"CWE-78: OS Command Injection\"]}}}";
    }

    private static String output(String... results) {
        return "{\"results\":[" + String.join(",", results) + "],\"errors\":[]}";
    }

    @Test
    void fr22_resultsAreReadWorstFirstWithRepositoryPaths() throws Exception {
        List<CodeFinding> f =
                SemgrepScanner.parse(
                        output(
                                result("a.info-rule", "/src/z.py", 9, "INFO"),
                                result("b.warn-rule", "/src/lib/b.js", 4, "WARNING"),
                                result("c.error-rule", "/src/app/a.py", 12, "ERROR")));
        assertEquals(3, f.size());
        assertEquals(Severity.HIGH, f.get(0).severity());
        assertEquals("app/a.py", f.get(0).path());
        assertEquals(12, f.get(0).line());
        assertEquals(Optional.of("CWE-78: OS Command Injection"), f.get(0).cwe());
        assertEquals(Severity.MEDIUM, f.get(1).severity());
        assertEquals(Severity.LOW, f.get(2).severity());
    }

    @Test
    void fr22_resultsPointingOutsideTheRepositoryOrIncompleteAreSkipped() throws Exception {
        List<CodeFinding> f =
                SemgrepScanner.parse(
                        output(
                                result("r.escape", "/src/../etc/passwd", 1, "ERROR"),
                                result("r.absolute", "/etc/passwd", 1, "ERROR"),
                                result("r.windows", "/src/C:\\\\x.py", 1, "ERROR"),
                                result("", "/src/a.py", 1, "ERROR"),
                                result("r.noline", "/src/a.py", 0, "ERROR"),
                                result("r.good", "/src/a.py", 2, "ERROR")));
        assertEquals(List.of("r.good"), f.stream().map(CodeFinding::rule).toList());
    }

    @Test
    void fr22_atMostTheLimitIsKept() throws Exception {
        String[] many = new String[SemgrepScanner.MAX_FINDINGS + 50];
        for (int i = 0; i < many.length; i++) {
            many[i] = result("r.x", "/src/a.py", i + 1, i % 2 == 0 ? "ERROR" : "INFO");
        }
        List<CodeFinding> f = SemgrepScanner.parse(output(many));
        assertEquals(SemgrepScanner.MAX_FINDINGS, f.size());
        assertEquals(Severity.HIGH, f.get(0).severity(), "the worst are kept");
    }

    @Test
    void fr22_textThatIsNotSemgrepOutputIsRefused() {
        assertThrows(CodeScanException.class, () -> SemgrepScanner.parse("not json"));
        assertThrows(CodeScanException.class, () -> SemgrepScanner.parse("{\"x\":1}"));
    }

    @Test
    void nfr3_theContainerReadsTheCodeReadOnlyWithNoPrivilegesOrSecrets() throws Exception {
        List<List<String>> commands = new ArrayList<>();
        List<Map<String, String>> envs = new ArrayList<>();
        Processes docker =
                (command, workDir, env, timeout) -> {
                    commands.add(command);
                    envs.add(env);
                    Path out = mountedOut(command);
                    try {
                        Files.writeString(
                                out.resolve("results.json"),
                                output(result("r.good", "/src/a.py", 2, "ERROR")),
                                StandardCharsets.UTF_8);
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    return new Processes.Result(0, false, "");
                };
        Path ws = Files.createDirectory(dir.resolve("ws"));
        List<CodeFinding> f = new SemgrepScanner(docker, dir, Duration.ofMinutes(5)).scan(ws);
        assertEquals(1, f.size());
        List<String> c = commands.get(0);
        assertTrue(c.contains("--cap-drop=ALL"));
        assertTrue(c.contains("--security-opt=no-new-privileges"));
        assertTrue(c.contains("--volume=" + ws.toAbsolutePath() + ":/src:ro"), "code is read-only");
        assertTrue(c.contains("--metrics=off"));
        assertTrue(
                c.contains(SemgrepScanner.IMAGE) && SemgrepScanner.IMAGE.contains("@sha256:"),
                "the scanner image is pinned by digest");
        assertTrue(envs.get(0).isEmpty(), "no environment variable reaches the container");
        assertFalse(Files.exists(mountedOut(c)), "the results folder is deleted after the scan");
    }

    @Test
    void fr22_dockerProblemsBecomeMessagesForTheUser() throws Exception {
        Path ws = Files.createDirectory(dir.resolve("ws2"));
        CodeScanException down =
                assertThrows(
                        CodeScanException.class,
                        () ->
                                new SemgrepScanner(
                                                (c, w, e, t) ->
                                                        new Processes.Result(
                                                                1,
                                                                false,
                                                                "failed to connect to the docker API"
                                                                        + " at npipe"),
                                                dir,
                                                Duration.ofMinutes(5))
                                        .scan(ws));
        assertTrue(down.getMessage().contains("Docker is not running"), down.getMessage());
        CodeScanException missing =
                assertThrows(
                        CodeScanException.class,
                        () ->
                                new SemgrepScanner(
                                                (c, w, e, t) ->
                                                        new Processes.Result(
                                                                -1,
                                                                false,
                                                                "could not start docker"),
                                                dir,
                                                Duration.ofMinutes(5))
                                        .scan(ws));
        assertTrue(missing.getMessage().contains("not installed"), missing.getMessage());
    }

    @Test
    void fr22_aScanOverTheTimeLimitIsKilled() throws Exception {
        Path ws = Files.createDirectory(dir.resolve("ws3"));
        List<List<String>> commands = new ArrayList<>();
        Processes slow =
                (command, workDir, env, timeout) -> {
                    commands.add(command);
                    return new Processes.Result(-1, true, "");
                };
        CodeScanException e =
                assertThrows(
                        CodeScanException.class,
                        () -> new SemgrepScanner(slow, dir, Duration.ofMinutes(10)).scan(ws));
        assertTrue(e.getMessage().contains("longer than 10 minutes"));
        assertEquals("kill", commands.get(1).get(1));
    }

    private static Path mountedOut(List<String> command) {
        for (String a : command) {
            if (a.startsWith("--volume=") && a.endsWith(":/out")) {
                return Path.of(a.substring("--volume=".length(), a.length() - ":/out".length()));
            }
        }
        throw new AssertionError("no results folder mounted");
    }
}
