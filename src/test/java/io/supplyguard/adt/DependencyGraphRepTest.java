package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * White-box: the representation invariant is checked by assertions. Partitions. corruption: an edge
 * to a vertex that is not in the graph (by reflection).
 */
@Tag("whitebox")
class DependencyGraphRepTest {
    @Test
    void t32_corruptedStateTripsCheckRep() throws ReflectiveOperationException {
        DependencyGraph graph = new DependencyGraph();
        Dependency a = new Dependency(Ecosystem.NPM, "a", "1.0.0", true, Optional.empty());
        graph.add(a);
        Field edges = DependencyGraph.class.getDeclaredField("edges");
        edges.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Set<String>> map = (Map<String, Set<String>>) edges.get(graph);
        map.get("a@1.0.0").add("missing@9.9.9");
        assertThrows(AssertionError.class, graph::size);
    }
}
