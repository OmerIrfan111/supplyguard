package io.supplyguard.policy;

import io.supplyguard.core.Reachability;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Recursive operations on {@link Expr} trees. Each method is structural recursion with one case per
 * variant of the sealed interface, so the compiler checks that every case is handled. Depth is
 * bounded by {@link PolicyCompiler#MAX_DEPTH} and {@link PolicyCompiler#MAX_OPERATORS}.
 */
final class ExprOps {
    private ExprOps() {}

    static boolean evaluate(Expr expr, Facts facts) {
        return switch (expr) {
            case Expr.Not n -> !evaluate(n.operand(), facts);
            case Expr.And a -> evaluate(a.left(), facts) && evaluate(a.right(), facts);
            case Expr.Or o -> evaluate(o.left(), facts) || evaluate(o.right(), facts);
            case Expr.Compare c -> compare(c, facts);
        };
    }

    static String toText(Expr expr) {
        return switch (expr) {
            case Expr.Not n ->
                    "NOT "
                            + (n.operand() instanceof Expr.Compare
                                    ? toText(n.operand())
                                    : "(" + toText(n.operand()) + ")");
            case Expr.And a -> child(a.left()) + " AND " + child(a.right());
            case Expr.Or o -> child(o.left()) + " OR " + child(o.right());
            case Expr.Compare c -> c.field() + " " + c.op().symbol() + " " + c.value().toText();
        };
    }

    private static String child(Expr expr) {
        boolean binary = expr instanceof Expr.And || expr instanceof Expr.Or;
        return binary ? "(" + toText(expr) + ")" : toText(expr);
    }

    static Set<String> fieldsUsed(Expr expr) {
        Set<String> fields = new LinkedHashSet<>();
        for (Expr.Compare c : compares(expr)) {
            fields.add(c.field());
        }
        return Set.copyOf(fields);
    }

    static List<Expr.Compare> compares(Expr expr) {
        List<Expr.Compare> found = new ArrayList<>();
        collect(expr, found);
        return found;
    }

    private static void collect(Expr expr, List<Expr.Compare> found) {
        switch (expr) {
            case Expr.Not n -> collect(n.operand(), found);
            case Expr.And a -> {
                collect(a.left(), found);
                collect(a.right(), found);
            }
            case Expr.Or o -> {
                collect(o.left(), found);
                collect(o.right(), found);
            }
            case Expr.Compare c -> found.add(c);
        }
    }

    private static boolean compare(Expr.Compare c, Facts facts) {
        Field field =
                Field.byWord(c.field())
                        .filter(f -> f.accepts(c.value()))
                        .orElseThrow(() -> new IllegalStateException("Unvalidated: " + c));
        Op op = c.op();
        return switch (field) {
            case SEVERITY ->
                    op.test(facts.severity().compareTo(((Literal.Level) c.value()).severity()));
            case REACHABLE -> op.test(facts.reachability() == reachability(c.value()) ? 0 : 1);
            case CVSS ->
                    facts.cvss().isPresent()
                            && op.test(
                                    Double.compare(
                                            facts.cvss().getAsDouble(),
                                            ((Literal.Num) c.value()).value()));
            case PACKAGE ->
                    op.test(facts.packageName().equals(((Literal.Text) c.value()).value()) ? 0 : 1);
            case ECOSYSTEM ->
                    op.test(
                            facts.ecosystem()
                                            .name()
                                            .equalsIgnoreCase(((Literal.Text) c.value()).value())
                                    ? 0
                                    : 1);
            case DIRECT -> op.test(facts.direct() == ((Literal.Flag) c.value()).value() ? 0 : 1);
            case FIX_AVAILABLE ->
                    op.test(facts.fixAvailable() == ((Literal.Flag) c.value()).value() ? 0 : 1);
        };
    }

    private static Reachability reachability(Literal value) {
        if (value instanceof Literal.Flag f) {
            return f.value() ? Reachability.REACHABLE : Reachability.NOT_REACHABLE;
        }
        return Reachability.UNKNOWN;
    }
}
