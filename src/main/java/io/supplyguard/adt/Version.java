package io.supplyguard.adt;

import io.supplyguard.core.Ecosystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One release number of a package, ordered as its ecosystem orders versions (PEP 440 for PyPI,
 * semantic versioning for npm).
 *
 * <p>Abstraction function: AF(ecosystem, release, pre, post, dev, ids) = the release named by those
 * parts. Two versions are equal when they have the same ecosystem and the same order position, so
 * PyPI {@code 1.0} equals {@code 1.0.0}.
 *
 * <p>Rep invariant: {@code release} is not empty and has no negative part; {@code key} is {@code
 * release} without trailing zeros but at least one part; PyPI fields {@code preRank} is -1 or 0 to
 * 2, and {@code post}, {@code dev} and {@code preNum} are -1 or more; npm {@code ids} holds no
 * blank identifier; for npm the fields of PyPI have their "absent" values and the reverse.
 *
 * <p>Safety from rep exposure: every field is final and private; lists are unmodifiable copies;
 * {@link #release()} returns an unmodifiable list.
 *
 * <p>Thread safety: immutable.
 */
public final class Version implements Comparable<Version> {
    private static final int MAX_LENGTH = 64;
    private static final int FINAL_RANK = 3;
    private static final long ABSENT = -1;
    private static final Pattern PYPI =
            Pattern.compile(
                    "(\\d{1,18}(?:\\.\\d{1,18}){0,15})"
                            + "(?:\\.?(a|b|rc)(\\d{1,18}))?"
                            + "(?:\\.post(\\d{1,18}))?"
                            + "(?:\\.dev(\\d{1,18}))?"
                            + "(?:\\+[a-z0-9]{1,16}(?:\\.[a-z0-9]{1,16}){0,4})?",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern NPM =
            Pattern.compile(
                    "(0|[1-9]\\d{0,17})\\.(0|[1-9]\\d{0,17})\\.(0|[1-9]\\d{0,17})"
                            + "(?:-([0-9A-Za-z-]{1,64}(?:\\.[0-9A-Za-z-]{1,64}){0,15}))?"
                            + "(?:\\+[0-9A-Za-z-]{1,64}(?:\\.[0-9A-Za-z-]{1,64}){0,15})?");

    private final Ecosystem ecosystem;
    private final String text;
    private final List<Long> release;
    private final List<Long> key;
    private final int preRank;
    private final long preNum;
    private final long post;
    private final long dev;
    private final List<String> ids;

    private Version(
            Ecosystem ecosystem,
            String text,
            List<Long> release,
            int preRank,
            long preNum,
            long post,
            long dev,
            List<String> ids) {
        this.ecosystem = ecosystem;
        this.text = text;
        this.release = List.copyOf(release);
        List<Long> stripped = new ArrayList<>(release);
        while (stripped.size() > 1 && stripped.get(stripped.size() - 1) == 0) {
            stripped.remove(stripped.size() - 1);
        }
        this.key = List.copyOf(stripped);
        this.preRank = preRank;
        this.preNum = preNum;
        this.post = post;
        this.dev = dev;
        this.ids = List.copyOf(ids);
        assert checkRep();
    }

    /**
     * Reads a version.
     *
     * @param ecosystem the syntax to use
     * @param text the version, such as {@code 1.0rc1} (PyPI) or {@code 1.2.3-beta.1} (npm)
     * @return the version
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if text is not a valid version of the ecosystem or is longer
     *     than 64 characters
     * @requires true
     * @ensures the result's text form equals text
     */
    public static Version parse(Ecosystem ecosystem, String text) {
        Objects.requireNonNull(ecosystem, "ecosystem");
        Objects.requireNonNull(text, "text");
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Version is too long");
        }
        return ecosystem == Ecosystem.PYPI ? parsePypi(text) : parseNpm(text);
    }

    private static Version parsePypi(String text) {
        Matcher m = PYPI.matcher(text);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a valid PyPI version: " + text);
        }
        List<Long> release = new ArrayList<>();
        for (String part : m.group(1).split("\\.")) {
            release.add(number(part, text));
        }
        int preRank = (int) ABSENT;
        long preNum = ABSENT;
        if (m.group(2) != null) {
            preRank =
                    "a".equalsIgnoreCase(m.group(2)) ? 0 : "b".equalsIgnoreCase(m.group(2)) ? 1 : 2;
            preNum = number(m.group(3), text);
        }
        long post = m.group(4) == null ? ABSENT : number(m.group(4), text);
        long dev = m.group(5) == null ? ABSENT : number(m.group(5), text);
        return new Version(Ecosystem.PYPI, text, release, preRank, preNum, post, dev, List.of());
    }

    private static Version parseNpm(String text) {
        Matcher m = NPM.matcher(text);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a valid npm version: " + text);
        }
        List<Long> release =
                List.of(
                        number(m.group(1), text),
                        number(m.group(2), text),
                        number(m.group(3), text));
        List<String> ids = m.group(4) == null ? List.of() : List.of(m.group(4).split("\\."));
        return new Version(Ecosystem.NPM, text, release, (int) ABSENT, ABSENT, ABSENT, ABSENT, ids);
    }

    private static long number(String digits, String whole) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Number too large in version: " + whole);
        }
    }

    /**
     * Tells the ecosystem.
     *
     * @return the ecosystem this version belongs to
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
     * Gives the numeric release parts as written.
     *
     * @return the parts, for example {@code [1, 4, 2]} for {@code 1.4.2rc1}; never empty
     * @requires true
     * @ensures the result cannot be modified
     */
    public List<Long> release() {
        assert checkRep();
        List<Long> result = release;
        assert checkRep();
        return result;
    }

    /**
     * Orders versions of the same ecosystem.
     *
     * @param other the version to compare with
     * @return a negative number, zero or a positive number as this version is older than, equal to
     *     or newer than other
     * @throws NullPointerException if other is null
     * @throws IllegalArgumentException if other belongs to another ecosystem
     * @requires true
     * @ensures the order is total, transitive and consistent with {@link #equals}
     */
    @Override
    public int compareTo(Version other) {
        assert checkRep();
        Objects.requireNonNull(other, "other");
        if (other.ecosystem != ecosystem) {
            throw new IllegalArgumentException("Cannot compare versions of different ecosystems");
        }
        int result = compareRelease(key, other.key);
        if (result == 0) {
            result = ecosystem == Ecosystem.PYPI ? comparePypiTail(other) : compareIds(other);
        }
        assert checkRep();
        return result;
    }

    private static int compareRelease(List<Long> a, List<Long> b) {
        int size = Math.max(a.size(), b.size());
        for (int i = 0; i < size; i++) {
            long x = i < a.size() ? a.get(i) : 0;
            long y = i < b.size() ? b.get(i) : 0;
            if (x != y) {
                return Long.compare(x, y);
            }
        }
        return 0;
    }

    private int rank() {
        if (preRank >= 0) {
            return preRank;
        }
        return post < 0 && dev >= 0 ? -1 : FINAL_RANK;
    }

    private int comparePypiTail(Version other) {
        int result = Integer.compare(rank(), other.rank());
        if (result == 0) {
            result = Long.compare(preNum, other.preNum);
        }
        if (result == 0) {
            result = Long.compare(post, other.post);
        }
        if (result == 0) {
            result =
                    Long.compare(
                            dev < 0 ? Long.MAX_VALUE : dev,
                            other.dev < 0 ? Long.MAX_VALUE : other.dev);
        }
        return result;
    }

    private int compareIds(Version other) {
        if (ids.isEmpty() || other.ids.isEmpty()) {
            return Boolean.compare(ids.isEmpty(), other.ids.isEmpty());
        }
        int size = Math.min(ids.size(), other.ids.size());
        for (int i = 0; i < size; i++) {
            int result = compareId(ids.get(i), other.ids.get(i));
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(ids.size(), other.ids.size());
    }

    private static int compareId(String a, String b) {
        boolean aNumeric = a.chars().allMatch(Character::isDigit);
        boolean bNumeric = b.chars().allMatch(Character::isDigit);
        if (aNumeric && bNumeric) {
            return new java.math.BigInteger(a).compareTo(new java.math.BigInteger(b));
        }
        if (aNumeric != bNumeric) {
            return aNumeric ? -1 : 1;
        }
        return a.compareTo(b);
    }

    /**
     * Tells whether another object is the same version.
     *
     * @param o the object to compare with
     * @return true exactly when o is a version of the same ecosystem with the same order position
     * @requires true
     * @ensures the result is symmetric and consistent with {@link #hashCode}
     */
    @Override
    public boolean equals(Object o) {
        assert checkRep();
        boolean same = o instanceof Version v && v.ecosystem == ecosystem && compareTo(v) == 0;
        assert checkRep();
        return same;
    }

    /**
     * Gives a hash code.
     *
     * @return a value equal for equal versions
     * @requires true
     * @ensures equal versions give equal results
     */
    @Override
    public int hashCode() {
        assert checkRep();
        int hash = Objects.hash(ecosystem, key, rank(), preNum, post, dev, ids);
        assert checkRep();
        return hash;
    }

    /**
     * Gives the text this version was read from.
     *
     * @return the original text
     * @requires true
     * @ensures parsing the result in the same ecosystem gives an equal version
     */
    @Override
    public String toString() {
        assert checkRep();
        String result = text;
        assert checkRep();
        return result;
    }

    private boolean checkRep() {
        assert !release.isEmpty();
        assert release.stream().allMatch(p -> p >= 0);
        assert !key.isEmpty() && (key.size() == 1 || key.get(key.size() - 1) != 0);
        assert preRank >= -1 && preRank <= 2;
        assert preNum >= -1 && post >= -1 && dev >= -1;
        assert ids.stream().noneMatch(String::isBlank);
        assert ecosystem == Ecosystem.PYPI
                ? ids.isEmpty()
                : (preRank == -1 && post == -1 && dev == -1);
        return true;
    }
}
