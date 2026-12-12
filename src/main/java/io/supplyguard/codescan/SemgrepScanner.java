package io.supplyguard.codescan;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.actions.Processes;
import io.supplyguard.core.Severity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Checks a repository's code with Semgrep, the free open-source code scanner, inside a throw-away
 * Docker container (FR-22).
 *
 * <p>The code is mounted read-only and is only read by Semgrep, never run. The container drops
 * every Linux capability, may not gain privileges, is limited in memory, CPU and processes, and
 * gets no environment variable, so no SupplyGuard secret reaches it. It has network access only so
 * that Semgrep can download its community rules. Results are written as JSON to a second mounted
 * folder, so log lines cannot mix with them.
 */
public final class SemgrepScanner implements CodeScanner {
    /**
     * The Semgrep image used, pinned by version and digest so every run uses the same scanner;
     * Docker refuses an image under this name with any other content. Change both together.
     */
    public static final String IMAGE =
            "semgrep/semgrep:1.188.0"
                    + "@sha256:6b9720fe4840fd9469f9189ce61a8cfa5ff6200c786e7ef5a822c3ec58f880c8";

    /** The Semgrep rule set: the community's default rules for common languages and secrets. */
    public static final String RULES = "p/default";

    /** The most findings kept from one scan, worst first. */
    public static final int MAX_FINDINGS = 200;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SRC = "/src/";

    private final Processes processes;
    private final Path tempRoot;
    private final Duration timeout;

    /**
     * Creates the scanner.
     *
     * @param processes starts docker
     * @param tempRoot where result folders are made
     * @param timeout the longest one scan may take
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if timeout is not positive
     * @requires tempRoot exists
     * @ensures nothing runs yet
     */
    public SemgrepScanner(Processes processes, Path tempRoot, Duration timeout) {
        this.processes = Objects.requireNonNull(processes, "processes");
        this.tempRoot = Objects.requireNonNull(tempRoot, "tempRoot");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("The timeout must be positive");
        }
        this.timeout = timeout;
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link CodeScanner}
     * @ensures as stated by {@link CodeScanner}; the result folder is deleted; on a time limit the
     *     container is killed
     */
    @Override
    public List<CodeFinding> scan(Path workspace) throws CodeScanException {
        Objects.requireNonNull(workspace, "workspace");
        Path out = null;
        try {
            out = Files.createTempDirectory(tempRoot, "code");
            String name = "supplyguard-code-" + UUID.randomUUID();
            Processes.Result r =
                    processes.run(command(name, workspace, out), workspace, Map.of(), timeout);
            if (r.timedOut()) {
                processes.run(
                        List.of("docker", "kill", name),
                        workspace,
                        Map.of(),
                        Duration.ofSeconds(30));
                throw new CodeScanException(
                        "The code check took longer than "
                                + timeout.toMinutes()
                                + " minutes and was stopped.");
            }
            Path results = out.resolve("results.json");
            if (!Files.isRegularFile(results)) {
                throw new CodeScanException(failure(r.output()));
            }
            return parse(Files.readString(results, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new CodeScanException("SupplyGuard could not read the code check's results.");
        } finally {
            if (out != null) {
                deleteQuietly(out);
            }
        }
    }

    /** The docker command for one scan; package-private for tests. */
    static List<String> command(String name, Path workspace, Path out) {
        List<String> args = new ArrayList<>();
        args.add("docker");
        args.add("run");
        args.add("--rm");
        args.add("--name=" + name);
        args.add("--cap-drop=ALL");
        args.add("--security-opt=no-new-privileges");
        args.add("--memory=2g");
        args.add("--cpus=2");
        args.add("--pids-limit=512");
        args.add("--volume=" + workspace.toAbsolutePath() + ":/src:ro");
        args.add("--volume=" + out.toAbsolutePath() + ":/out");
        args.add("--workdir=/src");
        args.add(IMAGE);
        args.add("semgrep");
        args.add("scan");
        args.add("--config=" + RULES);
        args.add("--metrics=off");
        args.add("--disable-version-check");
        args.add("--json");
        args.add("--output=/out/results.json");
        args.add("--timeout=20");
        args.add("--max-target-bytes=1000000");
        args.add("--exclude=node_modules");
        args.add("--exclude=.git");
        args.add("--quiet");
        args.add("/src");
        return List.copyOf(args);
    }

    /** A message for the user when Semgrep wrote no results. */
    static String failure(String output) {
        String o = output.toLowerCase(Locale.ROOT);
        if (o.contains("docker_engine")
                || o.contains("dockerdesktop")
                || o.contains("cannot connect to the docker daemon")
                || o.contains("failed to connect to the docker api")
                || o.contains("is the docker daemon running")) {
            return "Docker is not running, so the code was not checked. Start Docker Desktop,"
                    + " then press Scan now.";
        }
        if (o.startsWith("could not start docker")) {
            return "Docker is not installed, so the code was not checked. Install Docker"
                    + " Desktop, then press Scan now.";
        }
        if (o.contains("semgrep.dev") || o.contains("failed to download")) {
            return "The code rules could not be downloaded. Check the internet connection, then"
                    + " press Scan now.";
        }
        return "The code check failed. Press Scan now to try again.";
    }

    /**
     * Reads Semgrep's JSON results. Results with a path outside the repository or no rule are
     * skipped; at most {@link #MAX_FINDINGS} are kept, worst first.
     *
     * @param json Semgrep's --json output
     * @return the findings, worst first, then by path and line
     * @throws CodeScanException if json is not Semgrep output
     * @requires json is not null
     * @ensures every finding's path passes {@link CodeFinding#safePath}
     */
    public static List<CodeFinding> parse(String json) throws CodeScanException {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new CodeScanException("The code check's results could not be read.");
        }
        if (root == null || !root.path("results").isArray()) {
            throw new CodeScanException("The code check's results could not be read.");
        }
        List<CodeFinding> out = new ArrayList<>();
        for (JsonNode r : root.path("results")) {
            String path = r.path("path").asText("");
            if (path.startsWith(SRC)) {
                path = path.substring(SRC.length());
            } else if (path.startsWith("./")) {
                path = path.substring(2);
            }
            String rule = r.path("check_id").asText("");
            int line = r.path("start").path("line").asInt(0);
            if (rule.isBlank() || line < 1 || !CodeFinding.safePath(path)) {
                continue;
            }
            JsonNode extra = r.path("extra");
            out.add(
                    new CodeFinding(
                            rule,
                            path,
                            line,
                            severity(extra.path("severity").asText("")),
                            extra.path("message").asText("").strip(),
                            cwe(extra.path("metadata").path("cwe"))));
        }
        out.sort(
                Comparator.comparing(CodeFinding::severity)
                        .reversed()
                        .thenComparing(CodeFinding::path)
                        .thenComparingInt(CodeFinding::line));
        return List.copyOf(out.subList(0, Math.min(out.size(), MAX_FINDINGS)));
    }

    /** Semgrep's ERROR, WARNING and INFO become high, medium and low. */
    static Severity severity(String semgrep) {
        return switch (semgrep.toUpperCase(Locale.ROOT)) {
            case "ERROR", "HIGH", "CRITICAL" -> Severity.HIGH;
            case "WARNING", "MEDIUM" -> Severity.MEDIUM;
            default -> Severity.LOW;
        };
    }

    private static Optional<String> cwe(JsonNode node) {
        JsonNode first = node.isArray() ? node.path(0) : node;
        String s = first.isTextual() ? first.asText().strip() : "";
        return s.isEmpty() ? Optional.empty() : Optional.of(s);
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder())
                    .forEach(
                            p -> {
                                try {
                                    Files.deleteIfExists(p);
                                } catch (IOException e) {
                                    // A leftover temporary file is harmless.
                                }
                            });
        } catch (IOException e) {
            // A leftover temporary folder is harmless.
        }
    }
}
