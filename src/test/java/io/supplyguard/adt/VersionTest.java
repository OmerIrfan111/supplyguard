package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Ecosystem;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Partitions. ecosystem: PyPI, npm; PyPI shape: release only, pre-release (a, b, rc), post, dev,
 * trailing zeros; npm shape: plain, pre-release identifiers numeric or text, build metadata;
 * invalid: empty, text, empty part, wrong part count, other ecosystem's syntax. Boundary values:
 * 1.0 versus 1.0.0, 1.0.dev1 versus 1.0a1, 1.0rc1 versus 1.0, numeric identifier 2 versus 11.
 */
@Tag("blackbox")
class VersionTest {
    private static Version py(String text) {
        return Version.parse(Ecosystem.PYPI, text);
    }

    private static Version npm(String text) {
        return Version.parse(Ecosystem.NPM, text);
    }

    private static void assertAscending(List<Version> versions) {
        for (int i = 0; i + 1 < versions.size(); i++) {
            assertTrue(versions.get(i).compareTo(versions.get(i + 1)) < 0, versions.toString());
            assertTrue(versions.get(i + 1).compareTo(versions.get(i)) > 0, versions.toString());
        }
    }

    @Test
    void fr6_pypiOrderFollowsPep440() {
        assertAscending(
                List.of(
                        py("1.0.dev1"),
                        py("1.0a1"),
                        py("1.0b2"),
                        py("1.0rc1"),
                        py("1.0"),
                        py("1.0.post1"),
                        py("1.0.1"),
                        py("1.1"),
                        py("2")));
    }

    @Test
    void fr6_pypiTrailingZerosDoNotMatter() {
        assertEquals(0, py("1.0").compareTo(py("1.0.0")));
        assertEquals(py("1.0"), py("1.0.0"));
        assertEquals(py("1.0").hashCode(), py("1.0.0").hashCode());
    }

    @Test
    void fr6_pypiLongNumbersCompareNumericallyNotAsText() {
        assertAscending(List.of(py("1.9"), py("1.10"), py("1.100")));
    }

    @Test
    void fr6_npmOrderFollowsSemver() {
        assertAscending(
                List.of(
                        npm("1.0.0-alpha"),
                        npm("1.0.0-alpha.1"),
                        npm("1.0.0-alpha.beta"),
                        npm("1.0.0-beta"),
                        npm("1.0.0-beta.2"),
                        npm("1.0.0-beta.11"),
                        npm("1.0.0-rc.1"),
                        npm("1.0.0"),
                        npm("1.0.1"),
                        npm("1.1.0"),
                        npm("2.0.0")));
    }

    @Test
    void fr6_npmBuildMetadataIsIgnored() {
        assertEquals(0, npm("1.0.0+build5").compareTo(npm("1.0.0")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "abc", "1..2", "1.", ".1", "1.0-", "1.0 beta", "v"})
    void fr6_malformedPypiVersionsAreRejected(String text) {
        assertThrows(IllegalArgumentException.class, () -> py(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1", "1.2", "1.2.3.4", "01.2.3", "1.2.3-", "v1.2.3", "1.2.x"})
    void fr6_malformedNpmVersionsAreRejected(String text) {
        assertThrows(IllegalArgumentException.class, () -> npm(text));
    }

    @Test
    void fr6_nullIsRejectedAndTextFormIsKept() {
        assertThrows(NullPointerException.class, () -> py(null));
        assertEquals("1.0.post1", py("1.0.post1").toString());
        assertEquals(Ecosystem.NPM, npm("1.2.3").ecosystem());
    }

    @Test
    void fr6_versionsOfDifferentEcosystemsCannotBeCompared() {
        assertThrows(IllegalArgumentException.class, () -> py("1.2.3").compareTo(npm("1.2.3")));
    }
}
