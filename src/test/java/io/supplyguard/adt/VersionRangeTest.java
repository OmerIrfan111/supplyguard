package io.supplyguard.adt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Ecosystem;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Partitions. ecosystem: PyPI, npm; operator: &lt;, &lt;=, &gt;, &gt;=, ==, !=, ~=, caret, tilde,
 * star; shape: single comparator, AND of comparators, OR of groups, spaces after operator; invalid:
 * empty text, garbage, empty range (lower above upper), unsupported operator. Boundary values: the
 * bound itself for each operator, one version below and above, a single-point range, a
 * pre-release of the upper bound.
 */
@Tag("blackbox")
class VersionRangeTest {
    private static boolean py(String range, String version) {
        return VersionRange.parse(Ecosystem.PYPI, range)
                .contains(Version.parse(Ecosystem.PYPI, version));
    }

    private static boolean npm(String range, String version) {
        return VersionRange.parse(Ecosystem.NPM, range)
                .contains(Version.parse(Ecosystem.NPM, version));
    }

    @Test
    void fr6_pypiBoundsAreInclusiveOrExclusiveAsWritten() {
        assertTrue(py("<2.0", "1.9.9"));
        assertFalse(py("<2.0", "2.0"));
        assertTrue(py("<=2.0", "2.0"));
        assertFalse(py("<=2.0", "2.0.1"));
        assertTrue(py(">1.0", "1.0.1"));
        assertFalse(py(">1.0", "1.0"));
        assertTrue(py(">=1.0", "1.0"));
        assertFalse(py(">=1.0", "0.9.9"));
    }

    @Test
    void fr6_pypiCombinedAndSpacedRanges() {
        assertTrue(py(">=1.0,<2.0", "1.0"));
        assertTrue(py(">=1.0,<2.0", "1.9.9"));
        assertFalse(py(">=1.0,<2.0", "2.0"));
        assertFalse(py(">=1.0,<2.0", "0.9"));
        assertTrue(py(">= 1.0, < 2.0", "1.5"));
    }

    @Test
    void fr6_pypiEqualityInequalityAndCompatibleRelease() {
        assertTrue(py("==1.5", "1.5.0"));
        assertFalse(py("==1.5", "1.5.1"));
        assertTrue(py("!=1.5", "1.5.1"));
        assertFalse(py("!=1.5", "1.5"));
        assertTrue(py("~=1.4.2", "1.4.9"));
        assertFalse(py("~=1.4.2", "1.5.0"));
        assertFalse(py("~=1.4.2", "1.4.1"));
    }

    @Test
    void fr6_preReleaseOfTheUpperBoundIsInsideAnExclusiveRange() {
        assertTrue(py("<2.0", "2.0rc1"));
    }

    @Test
    void fr6_npmCaretTildeAndStar() {
        assertTrue(npm("^1.2.3", "1.9.0"));
        assertFalse(npm("^1.2.3", "2.0.0"));
        assertFalse(npm("^1.2.3", "1.2.2"));
        assertTrue(npm("^0.2.3", "0.2.9"));
        assertFalse(npm("^0.2.3", "0.3.0"));
        assertTrue(npm("^0.0.3", "0.0.3"));
        assertFalse(npm("^0.0.3", "0.0.4"));
        assertTrue(npm("~1.2.3", "1.2.9"));
        assertFalse(npm("~1.2.3", "1.3.0"));
        assertTrue(npm("*", "9.9.9"));
    }

    @Test
    void fr6_npmAlternativesAndExactVersion() {
        assertTrue(npm(">=1.0.0 <2.0.0 || >=3.0.0", "1.5.0"));
        assertFalse(npm(">=1.0.0 <2.0.0 || >=3.0.0", "2.5.0"));
        assertTrue(npm(">=1.0.0 <2.0.0 || >=3.0.0", "3.0.0"));
        assertTrue(npm("1.2.3", "1.2.3"));
        assertFalse(npm("1.2.3", "1.2.4"));
    }

    @Test
    void fr6_singlePointRangeIsAllowed() {
        assertTrue(py(">=1.0,<=1.0", "1.0"));
        assertFalse(py(">=1.0,<=1.0", "1.0.1"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "  ", "garbage", ">=2.0,<1.0", ">1.0,<1.0", ">=1.0,<1.0", "<<2", "=>1"})
    void t37_invalidOrEmptyRangesCannotBeBuilt(String text) {
        assertThrows(
                IllegalArgumentException.class, () -> VersionRange.parse(Ecosystem.PYPI, text));
    }

    @Test
    void t37_emptyAlternativeIsRejectedInNpmToo() {
        assertThrows(
                IllegalArgumentException.class,
                () -> VersionRange.parse(Ecosystem.NPM, ">=2.0.0 <1.0.0 || >=3.0.0"));
    }

    @Test
    void fr6_versionOfAnotherEcosystemIsRejected() {
        VersionRange range = VersionRange.parse(Ecosystem.PYPI, "<2.0");
        assertThrows(
                IllegalArgumentException.class,
                () -> range.contains(Version.parse(Ecosystem.NPM, "1.0.0")));
    }
}
