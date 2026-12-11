package io.supplyguard.analyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Splits Python or JavaScript source into identifiers, string literals and punctuation, dropping
 * comments. Working on tokens instead of raw text means text inside comments and strings can never
 * look like code, which matters because repository files are untrusted (T6.3).
 *
 * <p>It is deliberately small: it recognizes what import and call analysis needs, not the full
 * languages. Known simplifications: JavaScript template literals are one string token, so code
 * inside {@code ${...}} is not analysed; a {@code /} is read as a regular expression after an
 * operator or opening bracket, as division otherwise.
 */
final class SourceLexer {
    enum Kind {
        IDENT,
        STRING,
        PUNCT,
        NEWLINE
    }

    record Token(Kind kind, String text, int line) {}

    private static final Set<String> PY_PREFIXES =
            Set.of(
                    "r", "b", "u", "f", "rb", "br", "fr", "rf", "R", "B", "U", "F", "Rb", "bR",
                    "RB", "BR", "Fr", "fR", "FR", "RF", "rF", "Rf");
    private static final String REGEX_BEFORE = "(,=:[!&|?{};+-*%<>~^";

    private final String src;
    private final boolean python;
    private final List<Token> out = new ArrayList<>();
    private int pos;
    private int line = 1;
    private int depth;

    private SourceLexer(String src, boolean python) {
        this.src = src;
        this.python = python;
    }

    static List<Token> python(String src) {
        return new SourceLexer(src, true).run();
    }

    static List<Token> javascript(String src) {
        return new SourceLexer(src, false).run();
    }

    private List<Token> run() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '\n') {
                if (python && depth == 0) {
                    out.add(new Token(Kind.NEWLINE, "\n", line));
                }
                line++;
                pos++;
            } else if (Character.isWhitespace(c)) {
                pos++;
            } else if (python && c == '\\' && peek(1) == '\n') {
                pos += 2;
                line++;
            } else if (python && c == '#') {
                skipToLineEnd();
            } else if (!python && c == '/' && peek(1) == '/') {
                skipToLineEnd();
            } else if (!python && c == '/' && peek(1) == '*') {
                skipBlockComment();
            } else if (c == '"' || c == '\'' || (!python && c == '`')) {
                string(c, false);
            } else if (!python && c == '/' && regexAllowed()) {
                regex();
            } else if (Character.isJavaIdentifierStart(c)) {
                identifier();
            } else if (Character.isDigit(c)) {
                while (pos < src.length()
                        && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                    pos++;
                }
            } else {
                if (c == '(' || c == '[' || c == '{') {
                    depth++;
                } else if ((c == ')' || c == ']' || c == '}') && depth > 0) {
                    depth--;
                }
                out.add(new Token(Kind.PUNCT, String.valueOf(c), line));
                pos++;
            }
        }
        if (python) {
            out.add(new Token(Kind.NEWLINE, "\n", line));
        }
        return out;
    }

    private char peek(int ahead) {
        int i = pos + ahead;
        return i < src.length() ? src.charAt(i) : '\0';
    }

    private void skipToLineEnd() {
        while (pos < src.length() && src.charAt(pos) != '\n') {
            pos++;
        }
    }

    private void skipBlockComment() {
        pos += 2;
        while (pos < src.length() && !(src.charAt(pos) == '*' && peek(1) == '/')) {
            if (src.charAt(pos) == '\n') {
                line++;
            }
            pos++;
        }
        pos = Math.min(src.length(), pos + 2);
    }

    private void identifier() {
        int start = pos;
        while (pos < src.length()
                && (Character.isJavaIdentifierPart(src.charAt(pos)))
                && !(python && src.charAt(pos) == '$')) {
            pos++;
        }
        String word = src.substring(start, pos);
        if (python
                && pos < src.length()
                && PY_PREFIXES.contains(word)
                && (src.charAt(pos) == '"' || src.charAt(pos) == '\'')) {
            string(src.charAt(pos), word.indexOf('r') >= 0 || word.indexOf('R') >= 0);
            return;
        }
        out.add(new Token(Kind.IDENT, word, line));
    }

    private void string(char quote, boolean raw) {
        int startLine = line;
        boolean triple = python && peek(1) == quote && peek(2) == quote;
        pos += triple ? 3 : 1;
        StringBuilder value = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (triple && c == quote && peek(1) == quote && peek(2) == quote) {
                pos += 3;
                break;
            }
            if (!triple && c == quote) {
                pos++;
                break;
            }
            if (!triple && c == '\n' && quote != '`') {
                break; // unterminated: stop at the line end, as the language would reject it
            }
            if (c == '\\' && !raw && pos + 1 < src.length()) {
                if (src.charAt(pos + 1) == '\n') {
                    line++;
                }
                value.append(src.charAt(pos + 1));
                pos += 2;
                continue;
            }
            if (c == '\n') {
                line++;
            }
            value.append(c);
            pos++;
        }
        out.add(new Token(Kind.STRING, value.toString(), startLine));
    }

    private boolean regexAllowed() {
        if (out.isEmpty()) {
            return true;
        }
        Token last = out.get(out.size() - 1);
        if (last.kind() == Kind.PUNCT) {
            return REGEX_BEFORE.contains(last.text());
        }
        return last.kind() == Kind.IDENT
                && Set.of(
                                "return", "typeof", "case", "do", "else", "in", "of", "new",
                                "delete", "void", "throw")
                        .contains(last.text());
    }

    private void regex() {
        pos++;
        boolean inClass = false;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '\n') {
                break;
            }
            if (c == '\\') {
                pos += 2;
                continue;
            }
            if (c == '[') {
                inClass = true;
            } else if (c == ']') {
                inClass = false;
            } else if (c == '/' && !inClass) {
                pos++;
                break;
            }
            pos++;
        }
        while (pos < src.length() && Character.isLetter(src.charAt(pos))) {
            pos++;
        }
        out.add(new Token(Kind.STRING, "<regex>", line));
    }
}
