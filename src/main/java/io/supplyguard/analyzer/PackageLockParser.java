package io.supplyguard.analyzer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.adt.DependencyGraph;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Builds the dependency tree from {@code package-lock.json} (lockfile version 2 or 3) without
 * running any package script. Input is untrusted. Thread-safe.
 *
 * <p>Each child is looked up the way Node does: first inside the parent's own {@code node_modules},
 * then in each enclosing one. The search is iterative and visits each lockfile entry at most once,
 * so cycles end.
 */
public final class PackageLockParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODULES = "node_modules/";
    private static final int MIN_LOCKFILE_VERSION = 2;

    private PackageLockParser() {}

    /**
     * Reads a lockfile.
     *
     * @param json content of package-lock.json
     * @return the graph; roots are the packages the project names itself, including development
     *     ones; two installed copies of a package at different versions are separate vertices
     * @throws ParseFailure if json is not valid, lockfileVersion is below 2, there is no packages
     *     section, or a reachable entry has no version
     * @requires json is not null
     * @ensures every vertex was reached from a root
     */
    public static DependencyGraph parse(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JsonProcessingException e) {
            throw new ParseFailure("package-lock.json is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            throw new ParseFailure("package-lock.json must be a JSON object");
        }
        if (root.path("lockfileVersion").asInt(0) < MIN_LOCKFILE_VERSION) {
            throw new ParseFailure("Only lockfileVersion 2 and 3 are supported");
        }
        JsonNode packages = root.path("packages");
        if (!packages.isObject() || !packages.has("")) {
            throw new ParseFailure("package-lock.json has no packages section");
        }
        DependencyGraph graph = new DependencyGraph();
        Map<String, Dependency> byPath = new HashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        for (String name : childNames(packages.get(""), true)) {
            String path = resolve(packages, "", name);
            if (path != null && !byPath.containsKey(path)) {
                Dependency d = dependency(packages, path, Optional.empty());
                byPath.put(path, d);
                graph.add(d);
                queue.add(path);
            }
        }
        while (!queue.isEmpty()) {
            String path = queue.poll();
            Dependency parent = byPath.get(path);
            for (String name : childNames(packages.get(path), false)) {
                String childPath = resolve(packages, path, name);
                if (childPath == null) {
                    continue;
                }
                Dependency child = byPath.get(childPath);
                if (child == null) {
                    child = dependency(packages, childPath, Optional.of(parent.name()));
                    byPath.put(childPath, child);
                    queue.add(childPath);
                }
                graph.add(child);
                graph.link(parent, child);
            }
        }
        return graph;
    }

    private static List<String> childNames(JsonNode entry, boolean includeDev) {
        List<String> names = new ArrayList<>();
        List<String> sections =
                includeDev
                        ? List.of("dependencies", "devDependencies", "optionalDependencies")
                        : List.of("dependencies", "optionalDependencies");
        for (String section : sections) {
            entry.path(section).fieldNames().forEachRemaining(names::add);
        }
        return names;
    }

    private static String resolve(JsonNode packages, String from, String name) {
        String prefix = from;
        while (true) {
            String candidate = prefix.isEmpty() ? MODULES + name : prefix + "/" + MODULES + name;
            if (packages.has(candidate)) {
                return candidate;
            }
            if (prefix.isEmpty()) {
                return null;
            }
            int at = prefix.lastIndexOf(MODULES);
            prefix = at <= 0 ? "" : prefix.substring(0, at - 1);
        }
    }

    private static Dependency dependency(JsonNode packages, String path, Optional<String> parent) {
        String name = path.substring(path.lastIndexOf(MODULES) + MODULES.length());
        String version = packages.get(path).path("version").asText("");
        if (version.isBlank()) {
            throw new ParseFailure("Lockfile entry has no version: " + path);
        }
        return new Dependency(Ecosystem.NPM, name, version, parent.isEmpty(), parent);
    }
}
