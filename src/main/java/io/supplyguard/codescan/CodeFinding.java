package io.supplyguard.codescan;

import io.supplyguard.core.Severity;
import java.util.Objects;
import java.util.Optional;

/**
 * One risky place in a repository's own code (FR-22). Every text comes from the scanner and so,
 * indirectly, from the scanned repository: it is untrusted and is shown as plain text only.
 *
 * @param rule the scanner's rule id
 * @param path the file, relative to the repository root, with forward slashes
 * @param line the first line, counted from 1
 * @param severity how serious the scanner thinks it is
 * @param message what is wrong and how to fix it
 * @param cwe the weakness class, such as "CWE-89: SQL Injection", if the rule names one
 */
public record CodeFinding(
        String rule,
        String path,
        int line,
        Severity severity,
        String message,
        Optional<String> cwe) {
    /** The longest text kept for a rule, a path or a weakness class. */
    public static final int MAX_SHORT = 300;

    /** The longest message kept. */
    public static final int MAX_MESSAGE = 1_000;

    /**
     * Validates and shortens long texts.
     *
     * @param rule the scanner's rule id
     * @param path the file, relative to the repository root
     * @param line the first line
     * @param severity how serious it is
     * @param message what is wrong
     * @param cwe the weakness class, if any
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if rule is blank, line is below 1, or path is blank,
     *     absolute, has a backslash or a ".." part
     * @requires true
     * @ensures texts are at most their limits; the record is immutable
     */
    public CodeFinding {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(cwe, "cwe");
        if (rule.isBlank()) {
            throw new IllegalArgumentException("A rule id is needed");
        }
        if (!safePath(path)) {
            throw new IllegalArgumentException("Not a path inside the repository");
        }
        if (line < 1) {
            throw new IllegalArgumentException("Lines are counted from 1");
        }
        rule = clip(rule, MAX_SHORT);
        message = clip(message, MAX_MESSAGE);
        cwe = cwe.map(c -> clip(c, MAX_SHORT));
    }

    /**
     * Tells whether a path stays inside the repository: relative, forward slashes only, no ".."
     * part and not too long.
     *
     * @param path a path from the scanner
     * @return true if it may be stored and linked to
     * @requires true
     * @ensures nothing is mutated
     */
    public static boolean safePath(String path) {
        if (path == null || path.isBlank() || path.length() > MAX_SHORT) {
            return false;
        }
        if (path.startsWith("/") || path.contains("\\") || path.contains(":")) {
            return false;
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals("..") || part.equals(".")) {
                return false;
            }
        }
        return true;
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
