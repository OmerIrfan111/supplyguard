package io.supplyguard.policy;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

/** The fields a policy may test, with the literals and operators each accepts. */
enum Field {
    SEVERITY("severity", "a severity (LOW, MEDIUM, HIGH or CRITICAL)", false),
    REACHABLE("reachable", "true, false or unknown", true),
    CVSS("cvss", "a number from 0 to 10", false),
    PACKAGE("package", "a string", true),
    ECOSYSTEM("ecosystem", "\"pypi\" or \"npm\"", true),
    DIRECT("direct", "true or false", true),
    FIX_AVAILABLE("fix_available", "true or false", true);

    private final String word;
    private final String expects;
    private final boolean equalityOnly;

    Field(String word, String expects, boolean equalityOnly) {
        this.word = word;
        this.expects = expects;
        this.equalityOnly = equalityOnly;
    }

    String word() {
        return word;
    }

    String expects() {
        return expects;
    }

    boolean equalityOnly() {
        return equalityOnly;
    }

    static Optional<Field> byWord(String word) {
        return Arrays.stream(values()).filter(f -> f.word.equals(word)).findFirst();
    }

    static String allWords() {
        return Arrays.stream(values()).map(Field::word).collect(Collectors.joining(", "));
    }

    /** Tells whether a literal suits this field. */
    boolean accepts(Literal value) {
        return switch (this) {
            case SEVERITY -> value instanceof Literal.Level;
            case REACHABLE -> value instanceof Literal.Flag || value instanceof Literal.Unknown;
            case CVSS -> value instanceof Literal.Num n && n.value() <= 10;
            case PACKAGE -> value instanceof Literal.Text;
            case ECOSYSTEM ->
                    value instanceof Literal.Text t
                            && (t.lower().equals("pypi") || t.lower().equals("npm"));
            case DIRECT, FIX_AVAILABLE -> value instanceof Literal.Flag;
        };
    }
}
