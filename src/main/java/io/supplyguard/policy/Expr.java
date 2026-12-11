package io.supplyguard.policy;

import java.util.Objects;
import java.util.Set;

/**
 * The condition of a rule, as a tree. Immutable. Positions in {@link Compare} are not part of
 * equality, so trees parsed from differently spaced text are equal.
 */
public sealed interface Expr {
    /**
     * Evaluates the condition.
     *
     * @param facts the finding's field values
     * @return whether the condition holds; a comparison with a missing value is false
     * @throws IllegalStateException if the tree has not passed {@link PolicyValidator}
     * @requires this tree passed {@link PolicyValidator}
     * @ensures nothing is mutated
     */
    default boolean evaluate(Facts facts) {
        return ExprOps.evaluate(this, facts);
    }

    /**
     * Prints the condition as policy text.
     *
     * @return text that parses back to an equal tree
     * @requires every number in the tree is finite
     * @ensures nothing is mutated
     */
    default String toText() {
        return ExprOps.toText(this);
    }

    /**
     * Lists the fields the condition reads.
     *
     * @return each field name once, as an unmodifiable set
     * @requires true
     * @ensures nothing is mutated
     */
    default Set<String> fieldsUsed() {
        return ExprOps.fieldsUsed(this);
    }

    /**
     * {@code NOT operand}.
     *
     * @param operand the negated condition
     */
    record Not(Expr operand) implements Expr {
        /**
         * Validates.
         *
         * @param operand the negated condition
         * @throws NullPointerException if operand is null
         * @requires true
         * @ensures operand() is not null
         */
        public Not {
            Objects.requireNonNull(operand, "operand");
        }
    }

    /**
     * {@code left AND right}.
     *
     * @param left first condition
     * @param right second condition
     */
    record And(Expr left, Expr right) implements Expr {
        /**
         * Validates.
         *
         * @param left first condition
         * @param right second condition
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures no component is null
         */
        public And {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    /**
     * {@code left OR right}.
     *
     * @param left first condition
     * @param right second condition
     */
    record Or(Expr left, Expr right) implements Expr {
        /**
         * Validates.
         *
         * @param left first condition
         * @param right second condition
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures no component is null
         */
        public Or {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    /**
     * {@code field op value}.
     *
     * @param field the field name as written
     * @param op the operator
     * @param value the constant
     * @param line line of the field in the policy, or 0 if built in code
     * @param column column of the field, counted from 1, or 0 if built in code
     */
    record Compare(String field, Op op, Literal value, int line, int column) implements Expr {
        /**
         * Validates.
         *
         * @param field the field name as written
         * @param op the operator
         * @param value the constant
         * @param line line of the field, or 0
         * @param column column of the field, or 0
         * @throws NullPointerException if an object argument is null
         * @throws IllegalArgumentException if line or column is negative
         * @requires true
         * @ensures no component is null
         */
        public Compare {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(op, "op");
            Objects.requireNonNull(value, "value");
            if (line < 0 || column < 0) {
                throw new IllegalArgumentException("Positions are not negative");
            }
        }

        /**
         * Compares field, operator and value, ignoring the position.
         *
         * @param other any object
         * @return whether other is a comparison of the same field, operator and value
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof Compare c
                    && field.equals(c.field)
                    && op == c.op
                    && value.equals(c.value);
        }

        /**
         * Hashes field, operator and value.
         *
         * @return a hash consistent with {@link #equals}
         * @requires true
         * @ensures nothing is mutated
         */
        @Override
        public int hashCode() {
            return Objects.hash(field, op, value);
        }
    }
}
