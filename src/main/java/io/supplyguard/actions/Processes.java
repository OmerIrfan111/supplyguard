package io.supplyguard.actions;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Starts external programs. Tests replace it so no program runs. */
@FunctionalInterface
public interface Processes {
    /**
     * The end of a program.
     *
     * @param exitCode exit status; 124 when the time limit stopped it, 127 when it could not start
     * @param timedOut whether the time limit stopped it
     * @param output combined standard output and error, possibly cut short
     */
    record Result(int exitCode, boolean timedOut, String output) {}

    /**
     * Runs a program and waits for it.
     *
     * @param command program and arguments, never passed through a shell
     * @param workDir working directory
     * @param env the complete environment; nothing is inherited from SupplyGuard
     * @param timeout longest wait
     * @return how it ended
     * @requires no argument is null; command is not empty
     * @ensures the program is no longer running when this returns
     */
    Result run(List<String> command, Path workDir, Map<String, String> env, Duration timeout);
}
