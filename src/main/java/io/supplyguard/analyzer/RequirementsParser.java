package io.supplyguard.analyzer;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads {@code requirements.txt} files, following {@code -r} includes recursively. The file content
 * is untrusted. Stateless, therefore thread-safe.
 *
 * <p>Recursion over includes: the subproblem is "the dependencies of one included file". Base
 * cases: a file with no include lines, or a file already finished. Termination: a file on the
 * current include chain is a cycle and raises an error, otherwise each call goes one level deeper
 * into a finite set of files, and a depth of more than {@value #MAX_INCLUDE_DEPTH} is refused.
 */
public final class RequirementsParser {
    /** The deepest chain of {@code -r} includes that is followed. */
    public static final int MAX_INCLUDE_DEPTH = 20;

    private static final Pattern INCLUDE = Pattern.compile("(?:-r|--requirement)(?:\\s+|=)(\\S+)");
    private static final Pattern PINNED =
            Pattern.compile(
                    "([A-Za-z0-9][A-Za-z0-9._-]*)(?:\\[[^\\]]*\\])?\\s*==\\s*([^\\s;,*]+)\\s*(?:;.*)?");
    private static final Pattern NAME_SEPARATORS = Pattern.compile("[-_.]+");

    /** Supplies file content by repository path. */
    @FunctionalInterface
    public interface FileSource {
        /**
         * Reads a file.
         *
         * @param path path inside the repository, using forward slashes
         * @return the content, or empty if there is no such file
         * @requires path is not null
         * @ensures nothing is changed
         */
        Optional<String> read(String path);
    }

    /**
     * What was found.
     *
     * @param dependencies pinned dependencies, all direct, in file order without repeats
     * @param skipped lines that gave no dependency, each with its text
     */
    public record Result(List<Dependency> dependencies, List<String> skipped) {
        /**
         * Copies the lists.
         *
         * @param dependencies pinned dependencies
         * @param skipped skipped lines
         * @requires no argument is null
         * @ensures both lists are unmodifiable
         */
        public Result {
            dependencies = List.copyOf(dependencies);
            skipped = List.copyOf(skipped);
        }
    }

    private RequirementsParser() {}

    /**
     * Reads a requirements file and everything it includes.
     *
     * @param path repository path of the file, with forward slashes
     * @param source where to read files from
     * @return the dependencies and the lines that were skipped
     * @throws ParseFailure if a file is missing, includes form a cycle or are nested deeper than
     *     the limit, or an include leaves the repository
     * @requires no argument is null
     * @ensures only files reachable from path are read
     */
    public static Result parse(String path, FileSource source) {
        Map<String, Dependency> found = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        read(path, source, new ArrayList<>(), new HashSet<>(), found, skipped);
        return new Result(new ArrayList<>(found.values()), skipped);
    }

    private static void read(
            String path,
            FileSource source,
            List<String> chain,
            Set<String> done,
            Map<String, Dependency> found,
            List<String> skipped) {
        if (chain.contains(path)) {
            throw new ParseFailure("Include cycle: " + String.join(" -> ", chain) + " -> " + path);
        }
        if (chain.size() > MAX_INCLUDE_DEPTH) {
            throw new ParseFailure(
                    "Includes are nested deeper than the depth limit of " + MAX_INCLUDE_DEPTH);
        }
        if (!done.add(path)) {
            return;
        }
        String content =
                source.read(path)
                        .orElseThrow(
                                () -> new ParseFailure("Cannot read requirements file: " + path));
        chain.add(path);
        for (String raw : content.split("\\R", -1)) {
            String line = raw.replaceFirst("(^|\\s)#.*$", "").strip();
            if (line.isEmpty()) {
                continue;
            }
            Matcher include = INCLUDE.matcher(line);
            Matcher pinned = PINNED.matcher(line);
            if (include.matches()) {
                read(resolve(path, include.group(1)), source, chain, done, found, skipped);
            } else if (pinned.matches()) {
                Dependency d =
                        new Dependency(
                                Ecosystem.PYPI,
                                normalise(pinned.group(1)),
                                pinned.group(2),
                                true,
                                Optional.empty());
                found.putIfAbsent(d.name() + "@" + d.version(), d);
            } else {
                skipped.add(line);
            }
        }
        chain.remove(chain.size() - 1);
    }

    private static String resolve(String from, String include) {
        if (include.startsWith("/") || include.contains(":") || include.contains("\\")) {
            throw new ParseFailure("Cannot follow include outside the repository: " + include);
        }
        String dir = from.contains("/") ? from.substring(0, from.lastIndexOf('/') + 1) : "";
        try {
            String joined = Path.of(dir + include).normalize().toString().replace('\\', '/');
            if (joined.startsWith("..")) {
                throw new ParseFailure("Include leaves the repository: " + include);
            }
            return joined;
        } catch (InvalidPathException e) {
            throw new ParseFailure("Invalid include path: " + include);
        }
    }

    /**
     * Gives the canonical form of a PyPI package name (PEP 503).
     *
     * @param name a package name
     * @return the name in lower case with each run of {@code -}, {@code _} and {@code .} replaced
     *     by one {@code -}
     * @throws NullPointerException if name is null
     * @requires true
     * @ensures the result is equal for names that PyPI treats as the same
     */
    public static String normalise(String name) {
        return NAME_SEPARATORS.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("-");
    }
}
