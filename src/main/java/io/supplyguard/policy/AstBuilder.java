package io.supplyguard.policy;

import io.supplyguard.core.Severity;
import java.util.List;
import java.util.Optional;
import org.antlr.v4.runtime.Token;

/**
 * Turns an ANTLR parse tree without syntax errors into {@link Rule} and {@link Expr} values. A
 * visitor, because each node returns a value built from its children's values.
 */
final class AstBuilder extends PolicyBaseVisitor<Expr> {
    List<Rule> rules(PolicyParser.PolicyContext tree) {
        return tree.policyRule().stream().map(this::rule).toList();
    }

    private Rule rule(PolicyParser.PolicyRuleContext ctx) {
        Token start = ctx.IF().getSymbol();
        return new Rule(
                start.getLine(),
                start.getCharPositionInLine() + 1,
                visit(ctx.expr()),
                ctx.action().stream().map(AstBuilder::action).toList(),
                ctx.CONTINUE() != null);
    }

    private static ActionSpec action(PolicyParser.ActionContext ctx) {
        Token t = ctx.getStart();
        int line = t.getLine();
        int column = t.getCharPositionInLine() + 1;
        return switch (ctx) {
            case PolicyParser.PrActionContext p ->
                    new ActionSpec(ActionSpec.Kind.PR, Optional.empty(), line, column);
            case PolicyParser.TicketActionContext p ->
                    new ActionSpec(ActionSpec.Kind.TICKET, Optional.empty(), line, column);
            case PolicyParser.AlertActionContext a ->
                    new ActionSpec(
                            ActionSpec.Kind.ALERT, Optional.of(a.channel.getText()), line, column);
            case PolicyParser.LogActionContext p ->
                    new ActionSpec(ActionSpec.Kind.LOG, Optional.empty(), line, column);
            default -> throw new IllegalStateException("Unknown action: " + ctx.getText());
        };
    }

    @Override
    public Expr visitNotExpr(PolicyParser.NotExprContext ctx) {
        return new Expr.Not(visit(ctx.expr()));
    }

    @Override
    public Expr visitAndExpr(PolicyParser.AndExprContext ctx) {
        return new Expr.And(visit(ctx.expr(0)), visit(ctx.expr(1)));
    }

    @Override
    public Expr visitOrExpr(PolicyParser.OrExprContext ctx) {
        return new Expr.Or(visit(ctx.expr(0)), visit(ctx.expr(1)));
    }

    @Override
    public Expr visitParenExpr(PolicyParser.ParenExprContext ctx) {
        return visit(ctx.expr());
    }

    @Override
    public Expr visitCompareExpr(PolicyParser.CompareExprContext ctx) {
        return new Expr.Compare(
                ctx.field.getText(),
                Op.parse(ctx.op.getText()),
                literal(ctx.literal().getStart()),
                ctx.field.getLine(),
                ctx.field.getCharPositionInLine() + 1);
    }

    private static Literal literal(Token t) {
        String text = t.getText();
        return switch (t.getType()) {
            case PolicyLexer.SEVERITY -> new Literal.Level(Severity.valueOf(text));
            case PolicyLexer.BOOL -> new Literal.Flag(Boolean.parseBoolean(text));
            case PolicyLexer.UNKNOWN -> new Literal.Unknown();
            case PolicyLexer.NUMBER -> new Literal.Num(Double.parseDouble(text));
            case PolicyLexer.STRING -> new Literal.Text(text.substring(1, text.length() - 1));
            default -> throw new IllegalStateException("Unknown literal: " + text);
        };
    }
}
