package io.supplyguard.actions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs programs with {@link ProcessBuilder}. The child gets only the environment it is given plus
 * PATH and, on Windows, SYSTEMROOT, so no SupplyGuard secret can reach it. Output goes to a file so
 * a hung program cannot block a read past the time limit. Stateless, therefore thread-safe.
 */
public final class SystemProcesses implements Processes {
    private static final int TIMED_OUT = 124;
    private static final int NOT_STARTED = 127;
    private static final int MAX_OUTPUT_CHARS = 200_000;

    /**
     * Creates the runner.
     *
     * @requires true
     * @ensures nothing runs yet
     */
    public SystemProcesses() {
        // stateless
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Processes}
     * @ensures as stated by {@link Processes}
     */
    @Override
    public Result run(
            List<String> command, Path workDir, Map<String, String> env, Duration timeout) {
        Path output = null;
        try {
            output = Files.createTempFile("supplyguard", ".out");
            ProcessBuilder pb =
                    new ProcessBuilder(command)
                            .directory(workDir.toFile())
                            .redirectErrorStream(true)
                            .redirectOutput(output.toFile());
            Map<String, String> childEnv = pb.environment();
            String path = childEnv.get("PATH");
            String root = childEnv.get("SYSTEMROOT");
            childEnv.clear();
            if (path != null) {
                childEnv.put("PATH", path);
            }
            if (root != null) {
                childEnv.put("SYSTEMROOT", root);
            }
            childEnv.putAll(env);
            Process process = pb.start();
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                return new Result(TIMED_OUT, true, read(output));
            }
            return new Result(process.exitValue(), false, read(output));
        } catch (IOException e) {
            return new Result(NOT_STARTED, false, "could not start " + command.get(0));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(TIMED_OUT, true, "interrupted");
        } finally {
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException ignored) {
                    // a leftover temporary file is harmless
                }
            }
        }
    }

    private static String read(Path output) throws IOException {
        String s = Files.readString(output, StandardCharsets.UTF_8);
        return s.length() > MAX_OUTPUT_CHARS ? s.substring(s.length() - MAX_OUTPUT_CHARS) : s;
    }
}
