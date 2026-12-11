package io.supplyguard.analyzer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls vulnerability identifiers and affected version ranges out of advisory text (FR-7). The text
 * is untrusted. Every pattern has bounded repetition, so long input cannot make matching take more
 * than linear time. Stateless, therefore thread-safe.
 *
 * <p>Known misses: "all versions", "1.0 to 1.5 inclusive" and ranges written only in other words
 * are not recognised; the result then has no range and the caller must treat the range as unknown.
 */
public final class AdvisoryExtractor {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE;
    private static final String VER = "v?(?<v>\\d[\\w.\\-]{0,30})";
    private static final Pattern CVE = Pattern.compile("\\bCVE-\\d{4}-\\d{4,7}\\b", FLAGS);
    private static final Pattern GHSA =
            Pattern.compile("\\bGHSA(?<rest>(?:-[23456789cfghjmpqrvwx]{4}){3})\\b", FLAGS);
    private static final Pattern SYMBOL =
            Pattern.compile("(?<![\\w.])(?<op><=|>=|<|>)\\s{0,2}(?<v>\\d[\\w.\\-]{0,30})", FLAGS);
    private static final Pattern BEFORE =
            Pattern.compile(
                    "\\b(?:before|prior to|earlier than|older than|below)\\s{1,3}(?:version\\s{1,3})?"
                            + VER,
                    FLAGS);
    private static final Pattern THROUGH =
            Pattern.compile(
                    "\\b(?:through|up to and including)\\s{1,3}(?:version\\s{1,3})?" + VER, FLAGS);
    private static final Pattern FROM =
            Pattern.compile("\\b(?:from|since)\\s{1,3}(?:version\\s{1,3})?" + VER, FLAGS);
    private static final Pattern AND_EARLIER =
            Pattern.compile(
                    "(?<![\\w.\\-])(?<v>\\d[\\w.\\-]{0,30})\\s{1,3}(?:and|or)\\s{1,3}(?:earlier|prior|older|below)\\b",
                    FLAGS);
    private static final Pattern AND_LATER =
            Pattern.compile(
                    "(?<![\\w.\\-])(?<v>\\d[\\w.\\-]{0,30})\\s{1,3}(?:and|or)\\s{1,3}(?:later|newer|above|higher)\\b",
                    FLAGS);

    /**
     * What was found in a text.
     *
     * @param ids upper-case CVE numbers and GHSA numbers (prefix upper case, rest lower case)
     * @param ranges comparator expressions such as {@code <2.0.1}, in order of appearance without
     *     repeats
     */
    public record Extraction(Set<String> ids, List<String> ranges) {
        /**
         * Copies the collections.
         *
         * @param ids identifiers found
         * @param ranges ranges found
         * @requires no argument is null
         * @ensures both collections are unmodifiable
         */
        public Extraction {
            ids = Set.copyOf(ids);
            ranges = List.copyOf(ranges);
        }
    }

    private AdvisoryExtractor() {}

    /**
     * Extracts identifiers and ranges.
     *
     * @param text advisory text, in any length
     * @return the identifiers and ranges found; empty parts if there are none
     * @throws NullPointerException if text is null
     * @requires true
     * @ensures nothing is mutated; the result depends only on text
     */
    public static Extraction extract(String text) {
        Set<String> ids = new TreeSet<>();
        Matcher cve = CVE.matcher(text);
        while (cve.find()) {
            ids.add(cve.group().toUpperCase(Locale.ROOT));
        }
        Matcher ghsa = GHSA.matcher(text);
        while (ghsa.find()) {
            ids.add("GHSA" + ghsa.group("rest").toLowerCase(Locale.ROOT));
        }
        TreeMap<Integer, String> byPosition = new TreeMap<>();
        Matcher symbol = SYMBOL.matcher(text);
        while (symbol.find()) {
            byPosition.putIfAbsent(symbol.start(), symbol.group("op") + clean(symbol.group("v")));
        }
        add(byPosition, BEFORE, "<", text);
        add(byPosition, THROUGH, "<=", text);
        add(byPosition, FROM, ">=", text);
        add(byPosition, AND_EARLIER, "<=", text);
        add(byPosition, AND_LATER, ">=", text);
        List<String> ranges = new ArrayList<>();
        for (String range : byPosition.values()) {
            if (!ranges.contains(range)) {
                ranges.add(range);
            }
        }
        return new Extraction(ids, ranges);
    }

    private static void add(TreeMap<Integer, String> out, Pattern p, String op, String text) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            out.putIfAbsent(m.start("v"), op + clean(m.group("v")));
        }
    }

    private static String clean(String version) {
        int end = version.length();
        while (end > 0 && (version.charAt(end - 1) == '.' || version.charAt(end - 1) == '-')) {
            end--;
        }
        return version.substring(0, end);
    }
}
