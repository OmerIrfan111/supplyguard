package io.supplyguard.policy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Channel;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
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
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. syntax: valid, missing THEN, bad operator, stray character, too deep nesting, too
 * long; meaning: unknown field, wrong literal type, wrong operator for the field, unknown channel,
 * blocked channel, no rules; evaluation: first match, CONTINUE, repeated action, no match; field
 * value: present, missing score; precedence: with and without parentheses. Boundary values: nesting
 * depth 200 and 201; empty file; file with only comments.
 */
@Tag("blackbox")
class PolicyLanguageTest {
    private static Finding finding(Severity severity, Reachability reachability, double cvss) {
        return finding(severity, reachability, OptionalDouble.of(cvss));
    }

    private static Finding finding(
            Severity severity, Reachability reachability, OptionalDouble cvss) {
        List<Evidence> evidence =
                reachability == Reachability.REACHABLE
                        ? List.of(new Evidence("app.py", 3))
                        : List.of();
        return new Finding(
                "f1",
                "me/x",
                "GHSA-x",
                new Dependency(Ecosystem.PYPI, "pyyaml", "5.3", true, Optional.empty()),
                reachability,
                severity,
                cvss,
                Optional.of("5.4"),
                evidence);
    }

    private static Policy compile(String text) {
        ParseResult result = PolicyCompiler.compile(text);
        assertEquals(List.of(), result.errors());
        return result.policy().orElseThrow();
    }

    private static List<Command> commands(String text, Finding finding) {
        return PolicyEvaluator.evaluate(compile(text), finding).commands();
    }

    private static Expr cmp(String field, Op op, Literal value) {
        return new Expr.Compare(field, op, value, 0, 0);
    }

    private static Set<Integer> errorLines(String text) {
        return PolicyCompiler.compile(text).errors().stream()
                .map(PolicyError::line)
                .collect(Collectors.toSet());
    }

    @Test
    void t42_srsExampleRuleWithSlackGivesPrAndAlert() {
        String rule = "IF severity >= HIGH AND reachable == true THEN pr, alert(slack)";
        Decision d =
                PolicyEvaluator.evaluate(
                        compile(rule), finding(Severity.HIGH, Reachability.REACHABLE, 7.5));
        assertEquals(
                List.of(new OpenFixPr("f1"), new SendAlert("f1", Channel.SLACK)), d.commands());
        assertEquals(List.of(1), d.ruleLines());
    }

    @Test
    void t43_notBindsTighterThanAndWhichBindsTighterThanOr() {
        Expr a = cmp("direct", Op.EQ, new Literal.Flag(true));
        Expr b = cmp("fix_available", Op.EQ, new Literal.Flag(true));
        Expr c = cmp("cvss", Op.GT, new Literal.Num(5));
        Policy plain =
                compile("IF NOT direct == true OR fix_available == true AND cvss > 5 THEN log");
        assertEquals(
                new Expr.Or(new Expr.Not(a), new Expr.And(b, c)), plain.rules().get(0).condition());
        Policy grouped =
                compile("IF NOT (direct == true OR fix_available == true) AND cvss > 5 THEN log");
        assertEquals(
                new Expr.And(new Expr.Not(new Expr.Or(a, b)), c),
                grouped.rules().get(0).condition());
    }

    @Test
    void t44_syntaxErrorsOnSeveralLinesAreAllReportedWithoutACrash() {
        String text =
                String.join(
                        "\n",
                        "IF severity >= HIGH THEN pr",
                        "IF severity >= HIGH pr",
                        "IF severity >= LOW THEN log",
                        "IF severity => LOW THEN log",
                        "IF severity >= LOW THEN log",
                        "IF severity >= LOW THEN log @");
        ParseResult result = assertDoesNotThrow(() -> PolicyCompiler.compile(text));
        assertTrue(result.policy().isEmpty());
        Set<Integer> lines =
                result.errors().stream().map(PolicyError::line).collect(Collectors.toSet());
        assertTrue(lines.containsAll(Set.of(2, 4, 6)), result.errors().toString());
        assertTrue(result.errors().stream().allMatch(e -> e.column() >= 1));
    }

    @Test
    void t45_unknownFieldWrongTypeAndWrongOperatorAreRejected() {
        assertEquals(Set.of(1), errorLines("IF colour == true THEN log"));
        assertEquals(Set.of(2), errorLines("IF cvss > 1 THEN log\nIF severity == true THEN log"));
        assertEquals(Set.of(1), errorLines("IF reachable >= true THEN log"));
        assertEquals(Set.of(1), errorLines("IF package > \"a\" THEN log"));
        assertEquals(Set.of(1), errorLines("IF cvss == HIGH THEN log"));
        assertEquals(Set.of(1), errorLines("IF cvss > 10.5 THEN log"));
        assertEquals(Set.of(1), errorLines("IF ecosystem == \"maven\" THEN log"));
    }

    @Test
    void t45_unknownAndBlockedChannelsAreRejected() {
        assertEquals(Set.of(1), errorLines("IF cvss > 1 THEN alert(email)"));
        ParseResult blocked = PolicyCompiler.compile("IF cvss > 1 THEN alert(telegram)");
        assertTrue(blocked.policy().isEmpty());
        assertTrue(blocked.errors().get(0).message().contains("telegram"));
    }

    @Test
    void t45_fileWithoutRulesIsRejected() {
        assertFalse(PolicyCompiler.compile("").errors().isEmpty());
        assertFalse(PolicyCompiler.compile("# only a comment\n").errors().isEmpty());
    }

    @Test
    void t46_firstMatchWinsUnlessContinue() {
        Finding high = finding(Severity.HIGH, Reachability.UNKNOWN, 7.0);
        assertEquals(
                List.of(new OpenTicket("f1")),
                commands("IF severity >= HIGH THEN ticket\nIF cvss > 1 THEN pr", high));
        assertEquals(
                List.of(new OpenTicket("f1"), new OpenFixPr("f1")),
                commands("IF severity >= HIGH THEN ticket CONTINUE\nIF cvss > 1 THEN pr", high));
    }

    @Test
    void t46_repeatedActionsAppearOnceAndNoMatchMeansLog() {
        Finding low = finding(Severity.LOW, Reachability.NOT_REACHABLE, 1.0);
        assertEquals(
                List.of(new WriteLog("f1")),
                commands("IF cvss > 0 THEN log, log CONTINUE\nIF cvss > 0 THEN log", low));
        Decision none = PolicyEvaluator.evaluate(compile("IF severity == CRITICAL THEN pr"), low);
        assertEquals(List.of(new WriteLog("f1")), none.commands());
        assertEquals(List.of(), none.ruleLines());
    }

    @Test
    void fr11_everyFieldCanBeTested() {
        Finding f = finding(Severity.MEDIUM, Reachability.UNKNOWN, 5.5);
        assertEquals(
                List.of(new OpenTicket("f1")),
                commands(
                        "IF package == \"pyyaml\" AND ecosystem == \"pypi\" AND direct == true"
                                + " AND fix_available == true AND reachable == unknown"
                                + " AND cvss >= 5.5 AND cvss < 6 AND severity != LOW THEN ticket",
                        f));
    }

    @Test
    void fr11_missingScoreNeverSatisfiesAScoreTest() {
        Finding f = finding(Severity.MEDIUM, Reachability.UNKNOWN, OptionalDouble.empty());
        assertEquals(List.of(new WriteLog("f1")), commands("IF cvss >= 0 THEN pr", f));
        assertEquals(List.of(new WriteLog("f1")), commands("IF cvss <= 10 THEN pr", f));
    }

    @Test
    void grammar_printingAndParsingAgainGivesTheSameTree() {
        for (String condition :
                List.of(
                        "NOT direct == true OR fix_available == true AND cvss > 5",
                        "NOT (direct == true OR fix_available == false) AND cvss <= 5.5",
                        "severity >= HIGH AND (reachable == true OR reachable == unknown)",
                        "package != \"left-pad\" OR NOT NOT ecosystem == \"npm\"")) {
            Expr tree = compile("IF " + condition + " THEN log").rules().get(0).condition();
            Expr again = compile("IF " + tree.toText() + " THEN log").rules().get(0).condition();
            assertEquals(tree, again, tree.toText());
        }
    }

    @Test
    void grammar_fieldsUsedCollectsEveryFieldOnce() {
        Expr tree =
                compile("IF NOT cvss > 1 OR (severity == LOW AND cvss < 9) THEN log")
                        .rules()
                        .get(0)
                        .condition();
        assertEquals(Set.of("cvss", "severity"), tree.fieldsUsed());
    }

    @Test
    void grammar_listenerCollectsTheAlertChannels() {
        ParseResult result =
                PolicyCompiler.compile(
                        "IF cvss > 9 THEN alert(github), alert(slack)\nIF cvss > 1 THEN alert(slack)");
        assertEquals(Set.of("github", "slack"), result.channels());
    }

    @Test
    void grammar_nestingHasADocumentedLimit() {
        String ok = "(".repeat(200) + "cvss > 1" + ")".repeat(200);
        assertEquals(List.of(), PolicyCompiler.compile("IF " + ok + " THEN log").errors());
        String deep = "(".repeat(201) + "cvss > 1" + ")".repeat(201);
        ParseResult result =
                assertDoesNotThrow(() -> PolicyCompiler.compile("IF " + deep + " THEN log"));
        assertTrue(result.policy().isEmpty());
        assertTrue(result.errors().get(0).message().contains("nested"));
    }

    @Test
    void grammar_overlongTextIsRejectedWithoutParsing() {
        ParseResult result = PolicyCompiler.compile("# " + "x".repeat(PolicyCompiler.MAX_LENGTH));
        assertTrue(result.policy().isEmpty());
        assertEquals(1, result.errors().size());
    }

    @Test
    void dsl4_identicalTextGivesTheSameHashAndOtherTextAnother() {
        assertEquals(
                compile("IF cvss > 1 THEN log").hash(), compile("IF cvss > 1 THEN log").hash());
        assertFalse(
                compile("IF cvss > 1 THEN log")
                        .hash()
                        .equals(compile("IF cvss > 2 THEN log").hash()));
    }
}
