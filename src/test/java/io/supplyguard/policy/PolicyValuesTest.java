package io.supplyguard.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Severity;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Rep invariants and equality of the policy value types. Partitions. operator: each of the six, on
 * comparison below, equal and above zero; literal: valid, negative or NaN number, string with a
 * quote or line break; action: alert with and without channel, other kinds with and without;
 * positions: equal trees at different positions; policy: malformed hash, rules that fail
 * validation; result: policy present together with errors.
 */
@Tag("whitebox")
class PolicyValuesTest {
    private static final String HASH = "a".repeat(64);

    @Test
    void operatorsAgreeWithTheirSymbols() {
        for (Op op : Op.values()) {
            assertEquals(op, Op.parse(op.symbol()));
        }
        assertThrows(IllegalArgumentException.class, () -> Op.parse("=>"));
        String table = "";
        for (Op op : Op.values()) {
            table +=
                    (op.test(-1) ? "1" : "0") + (op.test(0) ? "1" : "0") + (op.test(1) ? "1" : "0");
        }
        // EQ NE GE LE GT LT, each on -1, 0, +1
        assertEquals("010" + "101" + "011" + "110" + "001" + "100", table);
        assertTrue(Op.EQ.isEquality() && Op.NE.isEquality() && !Op.GE.isEquality());
    }

    @Test
    void literalsRejectValuesThePolicyCannotSpell() {
        assertThrows(IllegalArgumentException.class, () -> new Literal.Num(-1));
        assertThrows(IllegalArgumentException.class, () -> new Literal.Num(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Literal.Text("a\"b"));
        assertThrows(IllegalArgumentException.class, () -> new Literal.Text("a\nb"));
        assertEquals("7.5", new Literal.Num(7.5).toText());
        assertEquals("5", new Literal.Num(5).toText());
        assertEquals("\"npm\"", new Literal.Text("npm").toText());
        assertEquals("HIGH", new Literal.Level(Severity.HIGH).toText());
        assertEquals("unknown", new Literal.Unknown().toText());
    }

    @Test
    void positionsAreNotPartOfEquality() {
        Expr a = new Expr.Compare("cvss", Op.GT, new Literal.Num(1), 1, 4);
        Expr b = new Expr.Compare("cvss", Op.GT, new Literal.Num(1), 9, 2);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, new Expr.Compare("cvss", Op.GE, new Literal.Num(1), 1, 4));
        ActionSpec x = new ActionSpec(ActionSpec.Kind.ALERT, Optional.of("slack"), 1, 30);
        ActionSpec y = new ActionSpec(ActionSpec.Kind.ALERT, Optional.of("slack"), 2, 5);
        assertEquals(x, y);
        assertEquals(x.hashCode(), y.hashCode());
        assertNotEquals(x, new ActionSpec(ActionSpec.Kind.ALERT, Optional.of("github"), 1, 30));
    }

    @Test
    void onlyAnAlertHasAChannel() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new ActionSpec(ActionSpec.Kind.ALERT, Optional.empty(), 1, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ActionSpec(ActionSpec.Kind.PR, Optional.of("slack"), 1, 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ActionSpec(ActionSpec.Kind.PR, Optional.empty(), -1, 1));
    }

    @Test
    void policyAndResultKeepTheirInvariants() {
        Expr bad = new Expr.Compare("colour", Op.EQ, new Literal.Flag(true), 1, 4);
        ActionSpec log = new ActionSpec(ActionSpec.Kind.LOG, Optional.empty(), 1, 20);
        Rule rule = new Rule(1, 1, bad, List.of(log), false);
        assertThrows(IllegalArgumentException.class, () -> new Policy(List.of(rule), HASH));
        Expr good = new Expr.Compare("cvss", Op.GT, new Literal.Num(1), 1, 4);
        Rule ok = new Rule(1, 1, good, List.of(log), false);
        assertThrows(IllegalArgumentException.class, () -> new Policy(List.of(ok), "xyz"));
        assertThrows(IllegalArgumentException.class, () -> new Rule(1, 1, good, List.of(), false));
        Policy policy = new Policy(List.of(ok), HASH);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new ParseResult(
                                Optional.of(policy),
                                List.of(new PolicyError(1, 1, "x")),
                                java.util.Set.of()));
        assertFalse(
                new ParseResult(
                                Optional.empty(),
                                List.of(new PolicyError(2, 1, "b")),
                                java.util.Set.of())
                        .errors()
                        .isEmpty());
        assertEquals("3:7: oops", new PolicyError(3, 7, "oops").toString());
    }
}
