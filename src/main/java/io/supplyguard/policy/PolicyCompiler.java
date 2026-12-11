package io.supplyguard.policy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;

/**
 * Turns policy text into a checked {@link Policy} (DSL-1 to DSL-4). Policy text is untrusted, so
 * its size and nesting are limited before parsing, and every syntax error is collected instead of
 * printed or thrown.
 */
public final class PolicyCompiler {
    /** The longest policy text accepted, in characters. */
    public static final int MAX_LENGTH = 100_000;

    /** The deepest parenthesis nesting accepted. */
    public static final int MAX_DEPTH = 200;

    /** The most AND, OR and NOT operators accepted in one rule. */
    public static final int MAX_OPERATORS = 500;

    private PolicyCompiler() {}

    /**
     * Parses and checks policy text.
     *
     * @param text the policy file's content
     * @return the policy and the channels it uses, or every error found
     * @throws NullPointerException if text is null
     * @requires true
     * @ensures never throws for any non-null text; result.policy() is present if and only if the
     *     text is a valid policy
     */
    public static ParseResult compile(String text) {
        Objects.requireNonNull(text, "text");
        if (text.length() > MAX_LENGTH) {
            return failed(
                    List.of(
                            new PolicyError(
                                    1,
                                    1,
                                    "The policy is longer than " + MAX_LENGTH + " characters")),
                    Set.of());
        }
        Errors listener = new Errors();
        PolicyLexer lexer = new PolicyLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        lexer.addErrorListener(listener);
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        tokens.fill();
        Optional<PolicyError> tooBig = checkSize(tokens.getTokens());
        if (tooBig.isPresent()) {
            listener.errors.add(tooBig.get());
            return failed(listener.errors, Set.of());
        }
        PolicyParser parser = new PolicyParser(tokens);
        parser.removeErrorListeners();
        parser.addErrorListener(listener);
        PolicyParser.PolicyContext tree = parser.policy();
        if (!listener.errors.isEmpty()) {
            return failed(listener.errors, Set.of());
        }
        Set<String> channels = ChannelCollector.collect(tree);
        List<Rule> rules = new AstBuilder().rules(tree);
        List<PolicyError> problems = PolicyValidator.check(rules);
        if (!problems.isEmpty()) {
            return failed(problems, channels);
        }
        return new ParseResult(Optional.of(new Policy(rules, sha256(text))), List.of(), channels);
    }

    /**
     * Computes the identity of policy text.
     *
     * @param text policy text
     * @return SHA-256 of its UTF-8 bytes, as 64 lower-case hexadecimal digits
     * @throws NullPointerException if text is null
     * @requires true
     * @ensures equal texts give equal results
     */
    public static String sha256(String text) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime has SHA-256", e);
        }
    }

    private static ParseResult failed(List<PolicyError> errors, Set<String> channels) {
        return new ParseResult(Optional.empty(), errors, channels);
    }

    private static Optional<PolicyError> checkSize(List<Token> tokens) {
        int depth = 0;
        int operators = 0;
        for (Token t : tokens) {
            int type = t.getType();
            if (type == PolicyLexer.IF) {
                depth = 0;
                operators = 0;
            } else if (type == PolicyLexer.AND
                    || type == PolicyLexer.OR
                    || type == PolicyLexer.NOT) {
                if (++operators > MAX_OPERATORS) {
                    return Optional.of(
                            error(
                                    t,
                                    "A rule has more than "
                                            + MAX_OPERATORS
                                            + " AND, OR and NOT operators"));
                }
            } else if ("(".equals(t.getText())) {
                if (++depth > MAX_DEPTH) {
                    return Optional.of(
                            error(
                                    t,
                                    "Expressions are nested more than "
                                            + MAX_DEPTH
                                            + " levels deep"));
                }
            } else if (")".equals(t.getText())) {
                depth = Math.max(0, depth - 1);
            }
        }
        return Optional.empty();
    }

    private static PolicyError error(Token t, String message) {
        return new PolicyError(Math.max(1, t.getLine()), t.getCharPositionInLine() + 1, message);
    }

    /** Collects lexer and parser errors instead of printing them. */
    private static final class Errors extends BaseErrorListener {
        private final List<PolicyError> errors = new ArrayList<>();

        @Override
        public void syntaxError(
                Recognizer<?, ?> recognizer,
                Object offendingSymbol,
                int line,
                int charPositionInLine,
                String msg,
                RecognitionException e) {
            errors.add(new PolicyError(Math.max(1, line), charPositionInLine + 1, msg));
        }
    }
}
