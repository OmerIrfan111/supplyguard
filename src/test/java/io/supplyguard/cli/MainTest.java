package io.supplyguard.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Partitions. command: run, doctor, unknown; run: variables complete, one missing, no config file
 * (defaults), no token; doctor: no failures, a failure.
 */
@Tag("blackbox")
class MainTest {
    @TempDir Path dir;
    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private int execute(Map<String, String> env, CommandRunner runner, String... args) {
        return Main.execute(
                args, env, new PrintWriter(out, true), new PrintWriter(err, true), runner);
    }

    private Path config() throws IOException {
        return Files.writeString(
                dir.resolve("c.yaml"),
                "repos:\n  - name: me/demo\nllm: {provider: mock}\nreport: {channels: [github]}\n");
    }

    @Test
    void fr21_runWithoutAConfigFileUsesTheDefaults() {
        assumeTrue(Files.notExists(Path.of("config.yaml")), "a developer config.yaml is present");
        int code =
                execute(
                        Map.of("SUPPLYGUARD_GITHUB_TOKEN", "tok-1234"),
                        command -> new CommandRunner.Result(0, ""),
                        "run",
                        "--check");
        assertEquals(0, code, err.toString());
        assertTrue(out.toString().contains("built-in defaults"), out.toString());
        assertTrue(out.toString().contains("Settings are valid."));
    }

    @Test
    void fr21_runWithoutATokenSaysHowToMakeOne() throws IOException {
        int code =
                execute(
                        Map.of(),
                        command -> new CommandRunner.Result(0, ""),
                        "run",
                        "--check",
                        "--config",
                        config().toString());
        assertEquals(2, code);
        assertTrue(err.toString().contains("personal-access-tokens/new"), err.toString());
        assertTrue(err.toString().contains("SUPPLYGUARD_GITHUB_TOKEN"));
    }

    @Test
    void nfr4_startWithoutARequiredVariableNamesIt() throws IOException {
        int code =
                execute(
                        Map.of("SUPPLYGUARD_WEBHOOK_SECRET", "hook-1234"),
                        command -> new CommandRunner.Result(0, ""),
                        "run",
                        "--config",
                        config().toString());
        assertEquals(2, code);
        assertTrue(err.toString().contains("SUPPLYGUARD_GITHUB_TOKEN"), err.toString());
    }

    @Test
    void srs24_startWithCompleteSettingsSucceeds() throws IOException {
        int code =
                execute(
                        Map.of(
                                "SUPPLYGUARD_GITHUB_TOKEN", "tok-1234",
                                "SUPPLYGUARD_WEBHOOK_SECRET", "hook-1234"),
                        command -> new CommandRunner.Result(0, ""),
                        "run",
                        "--check",
                        "--config",
                        config().toString());
        assertEquals(0, code, err.toString());
        assertTrue(out.toString().contains("Settings are valid"), out.toString());
    }

    @Test
    void srs24_doctorExitsNonZeroWhenARequiredToolIsMissing() {
        int code =
                execute(
                        Map.of(),
                        command -> new CommandRunner.Result(127, "not found"),
                        "doctor",
                        "--config",
                        dir.resolve("x").toString());
        assertEquals(1, code);
        assertTrue(out.toString().contains("FAIL"), out.toString());
    }

    @Test
    void srs24_unknownCommandIsAUsageError() {
        assertEquals(2, execute(Map.of(), command -> new CommandRunner.Result(0, ""), "merge"));
    }
}
