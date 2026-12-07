package io.supplyguard.cli;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs programs with {@link ProcessBuilder}. Stateless and therefore thread-safe. */
final class ProcessRunner implements CommandRunner {
    private static final int TIMEOUT_SECONDS = 20;
    private static final int NOT_STARTED = 127;
    private static final int TIMED_OUT = 124;

    @Override
    public Result run(List<String> command) {
        try {
            // Output goes to a file so a hung program cannot block a read past the time limit.
            Path output = Files.createTempFile("supplyguard", ".out");
            output.toFile().deleteOnExit();
            Process process =
                    new ProcessBuilder(command)
                            .redirectErrorStream(true)
                            .redirectOutput(output.toFile())
                            .start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Result(TIMED_OUT, "timed out");
            }
            return new Result(
                    process.exitValue(),
                    new String(Files.readAllBytes(output), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new Result(NOT_STARTED, "could not start " + command.get(0));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(TIMED_OUT, "interrupted");
        }
    }
}
