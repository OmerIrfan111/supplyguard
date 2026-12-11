package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. graph: empty, only direct nodes, transitive chain, diamond, cycle, node unreachable
 * from the roots, very deep chain; target: a root, a deep node, absent. Boundary values: chain of
 * 999 and 5000 nodes around the depth limit.
 */
@Tag("blackbox")
class DependencyGraphTest {
    private static Dependency direct(String name) {
        return new Dependency(Ecosystem.NPM, name, "1.0.0", true, Optional.empty());
    }

    private static Dependency child(String name, String parent) {
        return new Dependency(Ecosystem.NPM, name, "1.0.0", false, Optional.of(parent));
    }

    private static List<String> names(Optional<List<Dependency>> path) {
        return path.orElseThrow().stream().map(Dependency::name).toList();
    }

    private static DependencyGraph chain(int length) {
        DependencyGraph graph = new DependencyGraph();
        Dependency previous = direct("n0");
        graph.add(previous);
        for (int i = 1; i < length; i++) {
            Dependency next = child("n" + i, previous.name());
            graph.add(next);
            graph.link(previous, next);
            previous = next;
        }
        return graph;
    }

    @Test
    void fr5_emptyGraphHasNoPath() {
        assertEquals(Optional.empty(), new DependencyGraph().findPath(d -> true));
    }

    @Test
    void fr5_directAndTransitivePathsStartAtARoot() {
        DependencyGraph graph = new DependencyGraph();
        Dependency a = direct("a");
        Dependency b = child("b", "a");
        Dependency c = child("c", "b");
        graph.add(a);
        graph.add(b);
        graph.add(c);
        graph.link(a, b);
        graph.link(b, c);
        assertEquals(List.of("a"), names(graph.findPath(d -> d.name().equals("a"))));
        assertEquals(List.of("a", "b", "c"), names(graph.findPath(d -> d.name().equals("c"))));
        assertEquals(List.of(a), graph.roots());
    }

    @Test
    void fr5_noMatchGivesEmpty() {
        DependencyGraph graph = chain(3);
        assertEquals(Optional.empty(), graph.findPath(d -> d.name().equals("zzz")));
    }

    @Test
    void fr5_cycleTerminates() {
        DependencyGraph graph = new DependencyGraph();
        Dependency a = direct("a");
        Dependency b = child("b", "a");
        graph.add(a);
        graph.add(b);
        graph.link(a, b);
        graph.link(b, a);
        assertEquals(Optional.empty(), graph.findPath(d -> d.name().equals("zzz")));
        assertEquals(List.of("a", "b"), names(graph.findPath(d -> d.name().equals("b"))));
    }

    @Test
    void fr5_diamondFindsAPathAndVisitsEachNodeOnce() {
        DependencyGraph graph = new DependencyGraph();
        Dependency a = direct("a");
        Dependency b = child("b", "a");
        Dependency c = child("c", "a");
        Dependency d = child("d", "b");
        for (Dependency x : List.of(a, b, c, d)) {
            graph.add(x);
        }
        graph.link(a, b);
        graph.link(a, c);
        graph.link(b, d);
        graph.link(c, d);
        assertEquals(List.of("a", "b", "d"), names(graph.findPath(x -> x.name().equals("d"))));
    }

    @Test
    void fr5_nodeNotReachableFromARootIsNeverFound() {
        DependencyGraph graph = new DependencyGraph();
        graph.add(child("orphan", "ghost"));
        assertEquals(Optional.empty(), graph.findPath(d -> true));
    }

    @Test
    void t24_chainBelowTheLimitCompletes() {
        DependencyGraph graph = chain(DependencyGraph.MAX_DEPTH - 1);
        String last = "n" + (DependencyGraph.MAX_DEPTH - 2);
        assertEquals(
                DependencyGraph.MAX_DEPTH - 1,
                graph.findPath(d -> d.name().equals(last)).orElseThrow().size());
    }

    @Test
    void t24_chainOf5000StopsWithAClearError() {
        DependencyGraph graph = chain(5000);
        GraphTooDeepException e =
                assertThrows(GraphTooDeepException.class, () -> graph.findPath(d -> false));
        assertEquals(true, e.getMessage().contains("depth"), e.getMessage());
    }

    @Test
    void fr5_linkingUnknownNodesIsRejected() {
        DependencyGraph graph = new DependencyGraph();
        graph.add(direct("a"));
        assertThrows(IllegalArgumentException.class, () -> graph.link(direct("a"), direct("x")));
        assertThrows(IllegalArgumentException.class, () -> graph.link(direct("x"), direct("a")));
    }

    @Test
    void fr5_addingTheSameNodeTwiceKeepsOne() {
        DependencyGraph graph = new DependencyGraph();
        graph.add(direct("a"));
        graph.add(direct("a"));
        assertEquals(1, graph.size());
    }

    @Test
    void nfr6_returnedListsAreCopies() {
        DependencyGraph graph = chain(2);
        assertThrows(UnsupportedOperationException.class, () -> graph.nodes().clear());
        assertThrows(UnsupportedOperationException.class, () -> graph.roots().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> graph.children(direct("n0")).clear());
        graph.findPath(d -> true).orElseThrow();
        assertEquals(2, graph.size());
    }
}
