package io.supplyguard.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.supplyguard.core.Channel;
import io.supplyguard.core.Command;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.OpenTicket;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.SendAlert;
import io.supplyguard.core.Severity;
import io.supplyguard.core.WriteLog;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * T4.8: every severity and reachability pair against policies/default.policy (FR-11, FR-13, FR-16,
 * FR-17, plan answers Q9 and Q10). Partitions: severity 4 values times reachability 3 values.
 */
@Tag("blackbox")
class DefaultPolicyTest {
    private static final String F = "f1";

    private static List<Command> fixAndAlert() {
        return List.of(
                new OpenFixPr(F),
                new SendAlert(F, Channel.GITHUB),
                new SendAlert(F, Channel.SLACK));
    }

    private static List<Command> expected(String kind) {
        return switch (kind) {
            case "FIX" -> fixAndAlert();
            case "TICKET" -> List.of(new OpenTicket(F));
            default -> List.of(new WriteLog(F));
        };
    }

    @ParameterizedTest
    @CsvSource({
        "CRITICAL,REACHABLE,FIX",
        "CRITICAL,UNKNOWN,FIX",
        "CRITICAL,NOT_REACHABLE,LOG",
        "HIGH,REACHABLE,FIX",
        "HIGH,UNKNOWN,TICKET",
        "HIGH,NOT_REACHABLE,LOG",
        "MEDIUM,REACHABLE,TICKET",
        "MEDIUM,UNKNOWN,TICKET",
        "MEDIUM,NOT_REACHABLE,LOG",
        "LOW,REACHABLE,LOG",
        "LOW,UNKNOWN,LOG",
        "LOW,NOT_REACHABLE,LOG"
    })
    void t48_defaultPolicyGivesTheExpectedCommands(
            Severity severity, Reachability reachability, String kind) throws IOException {
        Policy policy =
                PolicyCompiler.compile(Files.readString(Path.of("policies/default.policy")))
                        .policy()
                        .orElseThrow();
        Finding finding =
                new Finding(
                        F,
                        "me/x",
                        "GHSA-x",
                        new Dependency(Ecosystem.NPM, "lodash", "4.17.20", true, Optional.empty()),
                        reachability,
                        severity,
                        OptionalDouble.of(5.0),
                        Optional.of("4.17.21"),
                        reachability == Reachability.REACHABLE
                                ? List.of(new Evidence("index.js", 1))
                                : List.of());
        assertEquals(expected(kind), PolicyEvaluator.evaluate(policy, finding).commands());
    }
}
