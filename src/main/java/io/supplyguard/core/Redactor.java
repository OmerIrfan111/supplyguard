package io.supplyguard.core;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Removes secrets from text before it is shown or logged.
 *
 * <p>Abstraction function: AF(known) = the filter that hides every string in {@code known} and
 * every recognised token shape.
 *
 * <p>Rep invariant: {@code known} is ordered longest first and every entry is non-blank and at
 * least {@value #MIN_LENGTH} characters long.
 *
 * <p>Safety from rep exposure: {@code known} is a private unmodifiable copy and is never returned.
 *
 * <p>Thread safety: immutable.
 */
public final class Redactor {
    private static final int MIN_LENGTH = 4;
    private static final String MASK = "***";
    private static final Pattern TOKEN_SHAPES =
            Pattern.compile(
                    "gh[pousr]_[A-Za-z0-9]{20,}"
                            + "|github_pat_[A-Za-z0-9_]{20,}"
                            + "|AIza[A-Za-z0-9_-]{30,}"
                            + "|xox[abprs]-[A-Za-z0-9-]{10,}"
                            + "|https://hooks\\.slack\\.com/services/[A-Za-z0-9_/-]+"
                            + "|(?<=Bearer )[A-Za-z0-9._~+/=-]+");

    private final List<String> known;

    /**
     * Creates a redactor for the given secret values.
     *
     * @param secrets values to hide; blank values and values under four characters are ignored
     * @requires secrets and its elements are not null
     * @ensures later changes to secrets do not affect this object
     */
    public Redactor(Collection<String> secrets) {
        known =
                secrets.stream()
                        .filter(s -> !s.isBlank() && s.length() >= MIN_LENGTH)
                        .sorted(Comparator.comparingInt(String::length).reversed())
                        .toList();
        assert checkRep();
    }

    /**
     * Creates a redactor that hides the values of all SupplyGuard variables.
     *
     * @param env environment variables by name
     * @return a redactor for the values whose names start with {@code SUPPLYGUARD_}
     * @requires env, its keys and its values are not null
     * @ensures env is not modified
     */
    public static Redactor fromEnvironment(Map<String, String> env) {
        return new Redactor(
                env.entrySet().stream()
                        .filter(e -> e.getKey().startsWith(Secrets.PREFIX))
                        .map(Map.Entry::getValue)
                        .toList());
    }

    /**
     * Masks secrets in a piece of text.
     *
     * @param text the text to clean
     * @return text with every known secret and recognised token replaced by {@code ***}
     * @requires text is not null
     * @ensures the result contains no known secret value; nothing is mutated
     */
    public String redact(String text) {
        assert checkRep();
        String result = text;
        for (String secret : known) {
            result = result.replace(secret, MASK);
        }
        result = TOKEN_SHAPES.matcher(result).replaceAll(MASK);
        assert checkRep();
        return result;
    }

    private boolean checkRep() {
        int previous = Integer.MAX_VALUE;
        for (String secret : known) {
            assert !secret.isBlank() && secret.length() >= MIN_LENGTH;
            assert secret.length() <= previous;
            previous = secret.length();
        }
        return true;
    }
}
