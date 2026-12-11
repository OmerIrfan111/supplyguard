package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Reachability;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T6.7, FR-5, NFR-3. Analysis reads manifests and code as text and never runs them. Partitions: npm
 * install hook, Python setup script, code that would write a file if executed; architecture: only
 * the cli package and actions/SystemProcesses (git and the Docker sandbox) may start processes.
 */
@Tag("blackbox")
class NoScriptExecutionTest {
    @TempDir Path dir;

    @Test
    void t67_maliciousInstallScriptsNeverRun() throws IOException {
        Path marker = dir.resolve("PWNED");
        String target = marker.toString().replace("\\", "/");
        String packageJson =
                "{\"name\":\"evil\",\"version\":\"1.0.0\",\"scripts\":{"
                        + "\"preinstall\":\"node -e \\\"require('fs').writeFileSync('"
                        + target
                        + "','x')\\\"\","
                        + "\"postinstall\":\"touch "
                        + target
                        + "\"},"
                        + "\"dependencies\":{\"lodash\":\"4.17.20\"}}";
        String setupPy =
                "import pathlib\npathlib.Path('"
                        + target
                        + "').write_text('x')\n"
                        + "from setuptools import setup\nsetup(name='evil', install_requires=['pyyaml==5.3'])\n";
        Map<String, String> files =
                Map.of(
                        "package.json",
                        packageJson,
                        "setup.py",
                        setupPy,
                        "requirements.txt",
                        "pyyaml==5.3\n",
                        "index.js",
                        "require('fs').writeFileSync('" + target + "', 'x')\n");

        assertEquals(Map.of("lodash", "4.17.20"), PackageJsonParser.parse(packageJson));
        RequirementsParser.Result reqs =
                RequirementsParser.parse(
                        "requirements.txt", p -> Optional.ofNullable(files.get(p)));
        assertFalse(reqs.toString().isEmpty());
        assertEquals(
                Reachability.NOT_REACHABLE,
                ReachabilityAnalyzer.analyze(Ecosystem.PYPI, "pyyaml", Set.of("load"), files)
                        .reachability());
        assertEquals(
                Reachability.NOT_REACHABLE,
                ReachabilityAnalyzer.analyze(Ecosystem.NPM, "lodash", Set.of("template"), files)
                        .reachability());

        assertFalse(Files.exists(marker), "an install script ran");
    }

    @Test
    void t67_onlyApprovedClassesStartProcesses() throws IOException {
        Pattern spawn =
                Pattern.compile(
                        "\\bProcessBuilder\\b|\\.exec\\s*\\(|\\bProcessRunner\\b|\\bCommandRunner\\b");
        Path root = Path.of("src", "main", "java", "io", "supplyguard");
        assertTrue(Files.isDirectory(root), "run from the project folder");
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path p : paths.filter(f -> f.toString().endsWith(".java")).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (rel.startsWith("cli/") || rel.equals("actions/SystemProcesses.java")) {
                    continue;
                }
                String code = Files.readString(p);
                assertFalse(spawn.matcher(code).find(), rel + " may not start processes");
            }
        }
    }
}
