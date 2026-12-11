package io.supplyguard.policy;

import java.util.Arrays;

/** A comparison operator of the policy language. */
public enum Op {
    /** Equal. */
    EQ("=="),
    /** Not equal. */
    NE("!="),
    /** Greater than or equal. */
    GE(">="),
    /** Less than or equal. */
    LE("<="),
    /** Greater than. */
    GT(">"),
    /** Less than. */
    LT("<");

    private final String symbol;

    Op(String symbol) {
        this.symbol = symbol;
    }

    /**
     * Gives the operator as written in a policy.
     *
     * @return the symbol, such as {@code >=}
     * @requires true
     * @ensures nothing is mutated
     */
    public String symbol() {
        return symbol;
    }

    /**
     * Finds the operator written as a symbol.
     *
     * @param symbol one of {@code == != >= <= > <}
     * @return the operator
     * @throws IllegalArgumentException if symbol is not an operator
     * @requires true
     * @ensures result.symbol().equals(symbol)
     */
    public static Op parse(String symbol) {
        return Arrays.stream(values())
                .filter(op -> op.symbol.equals(symbol))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Not an operator: " + symbol));
    }

    /**
     * Tells whether this operator only asks about equality.
     *
     * @return true for {@code ==} and {@code !=}
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean isEquality() {
        return this == EQ || this == NE;
    }

    /**
     * Applies the operator to the result of a comparison.
     *
     * @param comparison negative, zero or positive, as from {@link Comparable#compareTo}, of the
     *     field value against the literal
     * @return whether "value op literal" holds
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean test(int comparison) {
        return switch (this) {
            case EQ -> comparison == 0;
            case NE -> comparison != 0;
            case GE -> comparison >= 0;
            case LE -> comparison <= 0;
            case GT -> comparison > 0;
            case LT -> comparison < 0;
        };
    }
}
