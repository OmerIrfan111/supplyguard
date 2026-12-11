package io.supplyguard.core;

import java.util.regex.Pattern;

/**
 * Makes untrusted text (advisory summaries, model explanations) inert before it is put in an issue,
 * pull request or chat message (NFR-3). It escapes HTML, removes Markdown links and images, defangs
 * URLs, breaks mentions so nobody is pinged, breaks code fences, drops control characters and caps
 * the length.
 */
public final class TextSanitizer {
    private static final Pattern IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern SCHEME = Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*)://");
    private static final Pattern MENTION = Pattern.compile("@(?=[A-Za-z0-9_-])");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");
    private static final String ELLIPSIS = "...";

    private TextSanitizer() {}

    /**
     * Cleans text.
     *
     * @param text untrusted text
     * @param maxChars longest result, at least 3
     * @return inert text of at most maxChars characters
     * @throws NullPointerException if text is null
     * @throws IllegalArgumentException if maxChars is below 3
     * @requires true
     * @ensures the result has no HTML tag, link, URL scheme, mention, code fence or control
     *     character other than newline and tab
     */
    public static String clean(String text, int maxChars) {
        if (maxChars < ELLIPSIS.length()) {
            throw new IllegalArgumentException("maxChars must be at least 3");
        }
        String s = CONTROL.matcher(text).replaceAll("");
        s = IMAGE.matcher(s).replaceAll("$1");
        s = LINK.matcher(s).replaceAll("$1");
        s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        s = SCHEME.matcher(s).replaceAll("$1[:]//");
        s = MENTION.matcher(s).replaceAll("(at)");
        s = s.replace("```", "'''");
        if (s.length() > maxChars) {
            s = s.substring(0, maxChars - ELLIPSIS.length()) + ELLIPSIS;
        }
        return s;
    }
}
