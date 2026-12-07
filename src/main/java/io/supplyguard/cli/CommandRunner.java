package io.supplyguard.cli;

import java.util.List;

/** Runs an external program. Implementations never use a shell. */
@FunctionalInterface
public interface CommandRunner {
    /**
     * The outcome of a program run.
     *
     * @param exitCode exit status; non-zero when the program failed, could not start or timed out
     * @param output standard output and error together
     */
    record Result(int exitCode, String output) {}

    /**
     * Runs a program and waits for it.
     *
     * @param command program name followed by its arguments
     * @return the outcome; failure to start or finish is reported in the exit code, not thrown
     * @requires command is not empty and has no null element
     * @ensures command is not modified
     */
    Result run(List<String> command);
}
