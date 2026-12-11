package io.supplyguard.decider;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.supplyguard.core.Reachability;
import io.supplyguard.core.Severity;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Partitions. score band: below 4, 4 to 6.9, 7 to 8.9, 9 to 10; reachability: reachable, unknown,
 * not reachable; score source: advisory, NVD, label, none. Boundary values: 0, 3.9, 4.0, 6.9, 7.0,
 * 8.9, 9.0, 10.
 */
@Tag("blackbox")
class SeverityCalculatorTest {
    private static SeverityCalculator.Result rate(
            OptionalDouble advisory, OptionalDouble nvd, Optional<Severity> label, Reachability r) {
        return SeverityCalculator.assess(advisory, nvd, label, r);
    }

    @ParameterizedTest
    @CsvSource({
        "0.0,LOW",
        "3.9,LOW",
        "4.0,MEDIUM",
        "6.9,MEDIUM",
        "7.0,HIGH",
        "8.9,HIGH",
        "9.0,CRITICAL",
        "10.0,CRITICAL"
    })
    void fr9_bandsApplyToReachableAndUnknownFindings(double score, Severity expected) {
        for (Reachability r : new Reachability[] {Reachability.REACHABLE, Reachability.UNKNOWN}) {
            SeverityCalculator.Result result =
                    rate(OptionalDouble.of(score), OptionalDouble.empty(), Optional.empty(), r);
            assertEquals(expected, result.severity());
            assertEquals(false, result.scoreMissing());
        }
    }

    @ParameterizedTest
    @EnumSource(Severity.class)
    void fr9_notReachableIsAlwaysLow(Severity label) {
        assertEquals(
                Severity.LOW,
                rate(
                                OptionalDouble.of(10.0),
                                OptionalDouble.empty(),
                                Optional.of(label),
                                Reachability.NOT_REACHABLE)
                        .severity());
    }

    @Test
    void fr9_advisoryScoreBeatsNvdScoreBeatsLabel() {
        assertEquals(
                Severity.LOW,
                rate(
                                OptionalDouble.of(1.0),
                                OptionalDouble.of(9.9),
                                Optional.of(Severity.HIGH),
                                Reachability.UNKNOWN)
                        .severity());
        assertEquals(
                Severity.CRITICAL,
                rate(
                                OptionalDouble.empty(),
                                OptionalDouble.of(9.9),
                                Optional.of(Severity.LOW),
                                Reachability.UNKNOWN)
                        .severity());
        assertEquals(
                Severity.HIGH,
                rate(
                                OptionalDouble.empty(),
                                OptionalDouble.empty(),
                                Optional.of(Severity.HIGH),
                                Reachability.UNKNOWN)
                        .severity());
    }

    @Test
    void fr9_noScoreAtAllMeansMediumAndIsMarked() {
        SeverityCalculator.Result result =
                rate(
                        OptionalDouble.empty(),
                        OptionalDouble.empty(),
                        Optional.empty(),
                        Reachability.REACHABLE);
        assertEquals(Severity.MEDIUM, result.severity());
        assertEquals(true, result.scoreMissing());
    }
}
