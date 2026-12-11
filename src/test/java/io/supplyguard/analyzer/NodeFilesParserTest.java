package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.supplyguard.adt.DependencyGraph;
import io.supplyguard.core.Dependency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. package.json: both sections, one section, none, not JSON, not an object, non-text
 * range; lockfile: nested packages, shared package, cycle, optional missing package, scoped name,
 * missing packages section, old lockfile version, entry without version.
 */
@Tag("blackbox")
class NodeFilesParserTest {
    private static final String LOCK =
            """
            {"lockfileVersion": 3, "packages": {
              "": {"dependencies": {"a": "^1.0.0"}, "devDependencies": {"@s/dev": "1.0.0"}},
              "node_modules/a": {"version": "1.2.0", "dependencies": {"b": "^2.0.0"}},
              "node_modules/b": {"version": "2.0.0", "dependencies": {"c": "1.0.0", "opt": "1"}},
              "node_modules/a/node_modules/c": {"version": "0.9.0"},
              "node_modules/c": {"version": "1.0.0", "dependencies": {"b": "2.0.0"}},
              "node_modules/@s/dev": {"version": "1.0.0"}
            }}
            """;

    private static List<String> path(DependencyGraph graph, String name) {
        return graph.findPath(d -> d.name().equals(name)).orElseThrow().stream()
                .map(d -> d.name() + "@" + d.version())
                .toList();
    }

    @Test
    void fr5_packageJsonGivesRangesOfBothSections() {
        Map<String, String> ranges =
                PackageJsonParser.parse(
                        "{\"name\":\"x\",\"dependencies\":{\"a\":\"^1.0.0\"},"
                                + "\"devDependencies\":{\"b\":\"~2.1.0\"}}");
        assertEquals(Map.of("a", "^1.0.0", "b", "~2.1.0"), ranges);
        assertEquals(Map.of(), PackageJsonParser.parse("{}"));
        assertEquals(
                Map.of("a", "1.0.0"),
                PackageJsonParser.parse("{\"dependencies\":{\"a\":\"1.0.0\"}}"));
    }

    @Test
    void fr5_packageJsonProblemsAreReported() {
        assertThrows(ParseFailure.class, () -> PackageJsonParser.parse("not json"));
        assertThrows(ParseFailure.class, () -> PackageJsonParser.parse("[1]"));
        assertThrows(ParseFailure.class, () -> PackageJsonParser.parse(""));
        assertThrows(
                ParseFailure.class, () -> PackageJsonParser.parse("{\"dependencies\":{\"a\":5}}"));
    }

    @Test
    void fr5_lockfileBuildsTransitiveTreeUsingNodeResolution() {
        DependencyGraph graph = PackageLockParser.parse(LOCK);
        assertEquals(List.of("a@1.2.0", "b@2.0.0"), path(graph, "b"));
        assertEquals(List.of("a@1.2.0", "b@2.0.0", "c@1.0.0"), path(graph, "c"));
        assertEquals(List.of("@s/dev@1.0.0"), path(graph, "@s/dev"));
    }

    @Test
    void fr5_lockfileMarksOnlyRootDependenciesAsDirect() {
        DependencyGraph graph = PackageLockParser.parse(LOCK);
        List<String> roots = graph.roots().stream().map(Dependency::name).sorted().toList();
        assertEquals(List.of("@s/dev", "a"), roots);
        Dependency c =
                graph.nodes().stream().filter(d -> d.name().equals("c")).findFirst().orElseThrow();
        assertEquals(Optional.of("b"), c.parent());
    }

    @Test
    void fr5_lockfileCycleAndMissingOptionalPackageAreHandled() {
        DependencyGraph graph = PackageLockParser.parse(LOCK);
        assertEquals(Optional.empty(), graph.findPath(d -> d.name().equals("opt")));
    }

    @Test
    void fr5_lockfileProblemsAreReported() {
        assertThrows(ParseFailure.class, () -> PackageLockParser.parse("{}"));
        assertThrows(ParseFailure.class, () -> PackageLockParser.parse("oops"));
        assertThrows(
                ParseFailure.class,
                () -> PackageLockParser.parse("{\"lockfileVersion\":1,\"dependencies\":{}}"));
        assertThrows(
                ParseFailure.class,
                () ->
                        PackageLockParser.parse(
                                "{\"lockfileVersion\":3,\"packages\":{\"\":{\"dependencies\":{\"a\":\"1\"}},"
                                        + "\"node_modules/a\":{}}}"));
    }
}
