package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Ecosystem;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-14. Partitions. VersionChooser: fixes above and below the current version, a fix still inside
 * another range, unreadable versions, limit; DependencyEditor: pinned, prefixed range, extras and
 * markers, comments, absent package, other sections, similar names.
 */
@Tag("blackbox")
class FixToolsTest {
    @Test
    void fr14_lowestSafeVersionsComeFirst() {
        assertEquals(
                List.of("4.17.21", "4.17.22"),
                VersionChooser.candidates(
                        Ecosystem.NPM,
                        "4.17.20",
                        List.of("<4.17.21"),
                        List.of("4.17.22", "4.17.21", "4.17.19", "4.18.0", "not-a-version"),
                        2));
        assertEquals(
                List.of("5.4"),
                VersionChooser.candidates(
                        Ecosystem.PYPI,
                        "5.3",
                        List.of(">=5.1,<5.4", "==5.4.0rc1"),
                        List.of("5.4"),
                        2));
    }

    @Test
    void fr14_fixStillInsideAnotherAffectedRangeIsSkipped() {
        assertEquals(
                List.of("1.5.0", "2.1.0"),
                VersionChooser.candidates(
                        Ecosystem.NPM,
                        "1.0.0",
                        List.of("<1.5.0", ">=2.0.0 <2.1.0"),
                        List.of("1.5.0", "2.0.0", "2.1.0"),
                        2));
        assertEquals(
                List.of(),
                VersionChooser.candidates(
                        Ecosystem.NPM, "1.0.0", List.of("<9.0.0"), List.of("2.0.0"), 2));
    }

    @Test
    void fr14_requirementsLineIsEditedInPlace() {
        String before =
                "# deps\nrequests==2.31.0\nPyYAML[extra]==5.3 ; python_version >= '3.8'  # pinned\npyyaml-ext==1.0\n";
        String after = DependencyEditor.editRequirements(before, "pyyaml", "5.4").orElseThrow();
        assertEquals(
                "# deps\nrequests==2.31.0\nPyYAML[extra]==5.4 ; python_version >= '3.8'  # pinned\npyyaml-ext==1.0\n",
                after);
        assertEquals(
                Optional.empty(),
                DependencyEditor.editRequirements("requests==1\n", "pyyaml", "5.4"));
        assertEquals(
                "pyyaml>=5.4\n",
                DependencyEditor.editRequirements("pyyaml>=5.1\n", "pyyaml", "5.4").orElseThrow());
    }

    @Test
    void fr14_packageJsonKeepsPrefixAndFormatting() {
        String before =
                "{\n  \"name\": \"demo\",\n  \"dependencies\": {\n    \"lodash\": \"^4.17.20\",\n"
                        + "    \"lodash-es\": \"4.17.20\"\n  },\n  \"devDependencies\": {\n    \"jest\": \"29.0.0\"\n  }\n}\n";
        String after = DependencyEditor.editPackageJson(before, "lodash", "4.17.21").orElseThrow();
        assertTrue(after.contains("\"lodash\": \"^4.17.21\""));
        assertTrue(after.contains("\"lodash-es\": \"4.17.20\""));
        assertEquals(before.length() + 0, after.length());
        assertEquals(Optional.empty(), DependencyEditor.editPackageJson(before, "react", "1.0.0"));
        assertTrue(
                DependencyEditor.editPackageJson(before, "jest", "29.7.0")
                        .orElseThrow()
                        .contains("\"jest\": \"29.7.0\""));
    }
}
