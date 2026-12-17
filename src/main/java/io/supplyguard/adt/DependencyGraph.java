package io.supplyguard.adt;

import io.supplyguard.core.Dependency;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The dependencies of one project and which package brought in which.
 *
 * <p>Abstraction function: AF(nodes, edges) = the directed graph whose vertices are the
 * dependencies in {@code nodes} and which has an edge from X to Y exactly when {@code edges} maps
 * X's key to a set holding Y's key. A vertex is a root when its dependency is direct.
 *
 * <p>Rep invariant: {@code nodes} and {@code edges} have the same keys; every key equals {@code
 * name@version} of its dependency; every edge joins two known vertices.
 *
 * <p>Safety from rep exposure: both maps are private and final; every method that returns
 * dependencies returns a new unmodifiable list, and {@link Dependency} is immutable.
 *
 * <p>Thread safety: every public method is synchronized on the instance, so each call is atomic.
 * Predicates passed to {@link #findPath} run while the lock is held and must not call the graph.
 *
 * <p>Search termination: see {@link #findPath}.
 */
public final class DependencyGraph {
    /** The deepest dependency chain {@link #findPath} follows before it gives up. */
    public static final int MAX_DEPTH = 1000;

    private final Map<String, Dependency> nodes = new LinkedHashMap<>();
    private final Map<String, Set<String>> edges = new LinkedHashMap<>();

    /**
     * Creates an empty graph.
     *
     * @requires true
     * @ensures size() is 0
     */
    public DependencyGraph() {
        assert checkRep();
    }

    private static String key(Dependency d) {
        return d.name() + "@" + d.version();
    }

    /**
     * Adds a dependency. Adding one that is already present changes nothing.
     *
     * @param dependency the dependency to add
     * @throws NullPointerException if dependency is null
     * @requires true
     * @ensures the graph contains dependency; no edge is changed
     */
    public synchronized void add(Dependency dependency) {
        assert checkRep();
        Objects.requireNonNull(dependency, "dependency");
        nodes.putIfAbsent(key(dependency), dependency);
        edges.putIfAbsent(key(dependency), new LinkedHashSet<>());
        assert checkRep();
    }

    /**
     * Records that a package brings in another.
     *
     * @param parent the package that depends on child
     * @param child the package depended on
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if either package was not added
     * @requires true
     * @ensures the graph has an edge from parent to child
     */
    public synchronized void link(Dependency parent, Dependency child) {
        assert checkRep();
        Objects.requireNonNull(parent, "parent");
        Objects.requireNonNull(child, "child");
        if (!nodes.containsKey(key(parent)) || !nodes.containsKey(key(child))) {
            throw new IllegalArgumentException("Both packages must be added before linking");
        }
        edges.get(key(parent)).add(key(child));
        assert checkRep();
    }

    /**
     * Counts the dependencies.
     *
     * @return the number of vertices
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized int size() {
        assert checkRep();
        int size = nodes.size();
        assert checkRep();
        return size;
    }

    /**
     * Lists all dependencies.
     *
     * @return every vertex in the order added, as an unmodifiable list
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<Dependency> nodes() {
        assert checkRep();
        List<Dependency> copy = List.copyOf(nodes.values());
        assert checkRep();
        return copy;
    }

    /**
     * Lists the direct dependencies.
     *
     * @return the vertices whose dependency is direct, in the order added, as an unmodifiable list
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<Dependency> roots() {
        assert checkRep();
        List<Dependency> direct = nodes.values().stream().filter(Dependency::direct).toList();
        assert checkRep();
        return direct;
    }

    /**
     * Lists what a package brings in.
     *
     * @param parent a package in the graph
     * @return its direct children in the order linked, as an unmodifiable list
     * @throws NullPointerException if parent is null
     * @throws IllegalArgumentException if parent was not added
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<Dependency> children(Dependency parent) {
        assert checkRep();
        Objects.requireNonNull(parent, "parent");
        Set<String> keys = edges.get(key(parent));
        if (keys == null) {
            throw new IllegalArgumentException("Unknown package " + key(parent));
        }
        List<Dependency> result = keys.stream().map(nodes::get).toList();
        assert checkRep();
        return result;
    }

    /**
     * Finds how a project reaches a dependency that matches a test, for example a vulnerable
     * package.
     *
     * <p>Method: depth-first search from each root. Base cases: the vertex matches the target
     * (success), the vertex was already visited (fail), or it has no unvisited children (fail).
     * <br>
     * Termination: every recursive call first marks one vertex visited and only calls children not
     * yet visited. The graph is finite, so the number of unvisited vertices strictly decreases and
     * the recursion stops. A depth limit of {@value #MAX_DEPTH} turns a very long chain into a
     * clear error instead of a stack overflow.
     *
     * @param target decides whether a dependency is the one wanted
     * @return the chain from a root to the first matching vertex found, root first; empty if no
     *     vertex reachable from a root matches
     * @throws NullPointerException if target is null
     * @throws GraphTooDeepException if a chain longer than {@value #MAX_DEPTH} is met
     * @requires target does not call methods of this graph
     * @ensures the graph is not changed; if present, the result's first element is direct and each
     *     element is linked to the next
     */
    public synchronized Optional<List<Dependency>> findPath(Predicate<Dependency> target) {
        assert checkRep();
        Objects.requireNonNull(target, "target");
        Set<String> visited = new HashSet<>();
        List<Dependency> path = new ArrayList<>();
        for (Dependency root : roots()) {
            if (!visited.contains(key(root)) && search(key(root), target, visited, path)) {
                assert checkRep();
                return Optional.of(List.copyOf(path));
            }
        }
        assert checkRep();
        return Optional.empty();
    }

    private boolean search(
            String current,
            Predicate<Dependency> target,
            Set<String> visited,
            List<Dependency> path) {
        if (path.size() >= MAX_DEPTH) {
            throw new GraphTooDeepException(
                    "Dependency chain is deeper than the depth limit of " + MAX_DEPTH);
        }
        visited.add(current);
        Dependency node = nodes.get(current);
        path.add(node);
        if (target.test(node)) {
            return true;
        }
        for (String child : edges.get(current)) {
            if (!visited.contains(child) && search(child, target, visited, path)) {
                return true;
            }
        }
        path.remove(path.size() - 1);
        return false;
    }

    private boolean checkRep() {
        assert nodes.keySet().equals(edges.keySet());
        for (Map.Entry<String, Dependency> e : nodes.entrySet()) {
            assert e.getKey().equals(key(e.getValue()));
        }
        for (Set<String> targets : edges.values()) {
            assert nodes.keySet().containsAll(targets);
        }
        return true;
    }
}
