package io.supplyguard.core;

/**
 * A place in the project's source that uses vulnerable code. Immutable.
 *
 * @param file path inside the repository
 * @param line line number, starting at 1
 */
public record Evidence(String file, int line) {
    /**
     * Validates.
     *
     * @param file path inside the repository
     * @param line line number
     * @throws NullPointerException if file is null
     * @throws IllegalArgumentException if file is blank or line is below 1
     * @requires true
     * @ensures line() is at least 1
     */
    public Evidence {
        Checks.text(file, "file");
        if (line < 1) {
            throw new IllegalArgumentException("line must be at least 1");
        }
    }
}
