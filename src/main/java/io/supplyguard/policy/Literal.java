package io.supplyguard.policy;

import io.supplyguard.core.Severity;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;

/** A constant on the right of a comparison. Immutable. */
public sealed interface Literal {
    /**
     * Prints the literal as policy text.
     *
     * @return text that the parser reads back as an equal literal
     * @requires true
     * @ensures nothing is mutated
     */
    String toText();

    /**
     * Names the kind of literal, for error messages.
     *
     * @return a short description such as "a number"
     * @requires true
     * @ensures nothing is mutated
     */
    String describe();

    /**
     * A severity level.
     *
     * @param severity the level
     */
    record Level(Severity severity) implements Literal {
        /**
         * Validates.
         *
         * @param severity the level
         * @throws NullPointerException if severity is null
         * @requires true
         * @ensures severity() is not null
         */
        public Level {
            Objects.requireNonNull(severity, "severity");
        }

        /**
         * Prints the level.
         *
         * @return the level name, such as HIGH
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String toText() {
            return severity.name();
        }

        /**
         * Names this kind.
         *
         * @return "a severity"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String describe() {
            return "a severity";
        }
    }

    /**
     * {@code true} or {@code false}.
     *
     * @param value the truth value
     */
    record Flag(boolean value) implements Literal {
        /**
         * Prints the flag.
         *
         * @return "true" or "false"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String toText() {
            return Boolean.toString(value);
        }

        /**
         * Names this kind.
         *
         * @return "true or false"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String describe() {
            return "true or false";
        }
    }

    /** The word {@code unknown}. */
    record Unknown() implements Literal {
        /**
         * Prints the word.
         *
         * @return "unknown"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String toText() {
            return "unknown";
        }

        /**
         * Names this kind.
         *
         * @return "unknown"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String describe() {
            return "unknown";
        }
    }

    /**
     * A non-negative number.
     *
     * @param value the number
     */
    record Num(double value) implements Literal {
        /**
         * Validates.
         *
         * @param value the number
         * @throws IllegalArgumentException if value is negative or NaN
         * @requires true
         * @ensures value() is at least 0
         */
        public Num {
            if (!(value >= 0)) {
                throw new IllegalArgumentException("A number literal is not negative");
            }
        }

        /**
         * Prints the number without needless digits.
         *
         * @return digits, such as 5 or 7.5
         * @requires value() is finite
         * @ensures nothing is mutated
         */
        @Override
        public String toText() {
            return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }

        /**
         * Names this kind.
         *
         * @return "a number"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String describe() {
            return "a number";
        }
    }

    /**
     * A quoted string.
     *
     * @param value the text between the quotes
     */
    record Text(String value) implements Literal {
        /**
         * Validates.
         *
         * @param value the text between the quotes
         * @throws NullPointerException if value is null
         * @throws IllegalArgumentException if value has a quote or a line break
         * @requires true
         * @ensures value() has no quote or line break
         */
        public Text {
            Objects.requireNonNull(value, "value");
            if (value.contains("\"") || value.contains("\n") || value.contains("\r")) {
                throw new IllegalArgumentException("A string has no quote or line break");
            }
        }

        /**
         * Prints the string with quotes.
         *
         * @return the quoted text
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String toText() {
            return '"' + value + '"';
        }

        /**
         * Names this kind.
         *
         * @return "a string"
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public String describe() {
            return "a string";
        }

        /**
         * Gives the text in lower case, for case-blind comparison.
         *
         * @return value() in lower case
         * @requires true
         * @ensures nothing is mutated
         */
        public String lower() {
            return value.toLowerCase(Locale.ROOT);
        }
    }
}
