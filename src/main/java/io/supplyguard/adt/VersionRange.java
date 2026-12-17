package io.supplyguard.adt;

import io.supplyguard.core.Ecosystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A set of versions of one ecosystem, written as in advisories and dependency files: PyPI
 * specifiers ({@code >=1.0,<2.0}, {@code ~=1.4.2}) or npm ranges ({@code ^1.2.3}, {@code >=1.0.0
 * <2.0.0 || >=3.0.0}, {@code *}).
 *
 * <p>Abstraction function: AF(ecosystem, alternatives) = the set of versions that satisfy every
 * bound of at least one alternative.
 *
 * <p>Rep invariant: {@code alternatives} is not empty; every bound is of {@code ecosystem}; no
 * alternative is empty because its lower bound lies above its upper bound. An invalid range
 * therefore cannot be built, so no method needs a precondition about validity.
 *
 * <p>Safety from rep exposure: all fields are private and final and hold unmodifiable copies; no
 * method returns them.
 *
 * <p>Thread safety: immutable.
 */
public final class VersionRange {
    private static final int MAX_LENGTH = 500;
    private static final Pattern TOKEN =
            Pattern.compile(
                    "\\s*(<=|>=|==|!=|~=|=|<|>|\\^|~)?\\s*([0-9A-Za-z*][0-9A-Za-z.+*-]{0,63})\\s*,?\\s*");

    private enum Op {
        LT,
        LE,
        GT,
        GE,
        EQ,
        NE
    }

    private record Bound(Op op, Version version) {
        boolean admits(Version v) {
            int c = v.compareTo(version);
            return switch (op) {
                case LT -> c < 0;
                case LE -> c <= 0;
                case GT -> c > 0;
                case GE -> c >= 0;
                case EQ -> c == 0;
                case NE -> c != 0;
            };
        }
    }

    private final Ecosystem ecosystem;
    private final String text;
    private final List<List<Bound>> alternatives;

    private VersionRange(Ecosystem ecosystem, String text, List<List<Bound>> alternatives) {
        this.ecosystem = ecosystem;
        this.text = text;
        this.alternatives = alternatives.stream().map(List::copyOf).toList();
        assert checkRep();
    }

    /**
     * Reads a range.
     *
     * @param ecosystem the syntax to use
     * @param text the range
     * @return the range
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if text is blank, longer than 500 characters, not valid in
     *     the ecosystem, or describes no version at all (for example {@code >=2.0,<1.0})
     * @requires true
     * @ensures the result contains at least one version
     */
    public static VersionRange parse(Ecosystem ecosystem, String text) {
        Objects.requireNonNull(ecosystem, "ecosystem");
        Objects.requireNonNull(text, "text");
        if (text.isBlank() || text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Range must be 1 to " + MAX_LENGTH + " characters");
        }
        List<List<Bound>> alternatives = new ArrayList<>();
        for (String part : text.split("\\|\\|", -1)) {
            List<Bound> group = group(ecosystem, part);
            if (isEmpty(group)) {
                throw new IllegalArgumentException("Range contains no version: " + part.strip());
            }
            alternatives.add(group);
        }
        return new VersionRange(ecosystem, text, alternatives);
    }

    private static List<Bound> group(Ecosystem eco, String part) {
        String trimmed = part.strip();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Empty alternative in range");
        }
        List<Bound> bounds = new ArrayList<>();
        Matcher m = TOKEN.matcher(trimmed);
        int pos = 0;
        while (pos < trimmed.length()) {
            m.region(pos, trimmed.length());
            if (!m.lookingAt()) {
                throw new IllegalArgumentException("Cannot read range: " + trimmed);
            }
            pos = m.end();
            String op = m.group(1) == null ? "" : m.group(1);
            String v = m.group(2);
            if (v.equals("*")) {
                continue;
            }
            expand(eco, op, Version.parse(eco, v), bounds);
        }
        return bounds;
    }

    private static void expand(Ecosystem eco, String op, Version v, List<Bound> out) {
        switch (op) {
            case "<" -> out.add(new Bound(Op.LT, v));
            case "<=" -> out.add(new Bound(Op.LE, v));
            case ">" -> out.add(new Bound(Op.GT, v));
            case ">=" -> out.add(new Bound(Op.GE, v));
            case "!=" -> out.add(new Bound(Op.NE, v));
            case "", "=", "==" -> out.add(new Bound(Op.EQ, v));
            case "~=" -> {
                require(eco == Ecosystem.PYPI && v.release().size() >= 2, "~=");
                List<Long> parts = new ArrayList<>(v.release().subList(0, v.release().size() - 1));
                parts.set(parts.size() - 1, parts.get(parts.size() - 1) + 1);
                out.add(new Bound(Op.GE, v));
                out.add(new Bound(Op.LT, of(eco, parts)));
            }
            case "^" -> {
                require(eco == Ecosystem.NPM, "^");
                List<Long> p = v.release();
                int at = p.get(0) > 0 ? 0 : p.get(1) > 0 ? 1 : 2;
                out.add(new Bound(Op.GE, v));
                out.add(new Bound(Op.LT, of(eco, bump(p, at))));
            }
            case "~" -> {
                require(eco == Ecosystem.NPM, "~");
                out.add(new Bound(Op.GE, v));
                out.add(new Bound(Op.LT, of(eco, bump(v.release(), 1))));
            }
            default -> throw new IllegalArgumentException("Unsupported operator " + op);
        }
    }

    private static void require(boolean ok, String op) {
        if (!ok) {
            throw new IllegalArgumentException("Operator " + op + " is not valid here");
        }
    }

    private static List<Long> bump(List<Long> parts, int at) {
        List<Long> result = new ArrayList<>(parts);
        result.set(at, result.get(at) + 1);
        for (int i = at + 1; i < result.size(); i++) {
            result.set(i, 0L);
        }
        return result;
    }

    private static Version of(Ecosystem eco, List<Long> parts) {
        return Version.parse(eco, String.join(".", parts.stream().map(String::valueOf).toList()));
    }

    private static boolean isEmpty(List<Bound> group) {
        Bound lower = null;
        Bound upper = null;
        for (Bound b : group) {
            switch (b.op) {
                case GT, GE, EQ -> lower = tighter(lower, b, true);
                default -> {}
            }
            switch (b.op) {
                case LT, LE, EQ -> upper = tighter(upper, b, false);
                default -> {}
            }
        }
        if (lower == null || upper == null) {
            return false;
        }
        int c = lower.version.compareTo(upper.version);
        boolean bothInclusive = lower.op != Op.GT && upper.op != Op.LT;
        return c > 0 || (c == 0 && !bothInclusive);
    }

    private static Bound tighter(Bound current, Bound next, boolean lower) {
        if (current == null) {
            return next;
        }
        int c = next.version.compareTo(current.version);
        if (c == 0) {
            boolean exclusive = next.op == Op.GT || next.op == Op.LT;
            return exclusive ? next : current;
        }
        return (c > 0) == lower ? next : current;
    }

    /**
     * Tells whether a version is in the range.
     *
     * @param version the version to test
     * @return true exactly when version satisfies all bounds of some alternative
     * @throws NullPointerException if version is null
     * @throws IllegalArgumentException if version belongs to another ecosystem
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean contains(Version version) {
        assert checkRep();
        Objects.requireNonNull(version, "version");
        if (version.ecosystem() != ecosystem) {
            throw new IllegalArgumentException("Version is of another ecosystem");
        }
        boolean inside =
                alternatives.stream().anyMatch(g -> g.stream().allMatch(b -> b.admits(version)));
        assert checkRep();
        return inside;
    }

    /**
     * Tells the ecosystem.
     *
     * @return the ecosystem whose syntax and order this range uses
     * @requires true
     * @ensures nothing is mutated
     */
    public Ecosystem ecosystem() {
        assert checkRep();
        Ecosystem result = ecosystem;
        assert checkRep();
        return result;
    }

    /**
     * Gives the text this range was read from.
     *
     * @return the original text
     * @requires true
     * @ensures nothing is mutated
     */
    @Override
    public String toString() {
        assert checkRep();
        String result = text;
        assert checkRep();
        return result;
    }

    private boolean checkRep() {
        assert !alternatives.isEmpty();
        for (List<Bound> group : alternatives) {
            assert group.stream().allMatch(b -> b.version.ecosystem() == ecosystem);
            assert !isEmpty(group);
        }
        return true;
    }
}
