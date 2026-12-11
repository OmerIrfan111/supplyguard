package io.supplyguard.core;

import java.util.Objects;
import java.util.regex.Pattern;

/** Argument checks shared by the constructors of data objects. Stateless. */
public final class Checks {
    private static final Pattern REPOSITORY = Pattern.compile("[A-Za-z0-9-]+/[A-Za-z0-9._-]+");

    private Checks() {}

    /**
     * Requires text with visible content.
     *
     * @param value the text
     * @param name argument name used in the message
     * @return value
     * @throws NullPointerException if value is null
     * @throws IllegalArgumentException if value is blank
     * @requires name is not null
     * @ensures the result is not blank
     */
    public static String text(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    /**
     * Requires a repository name of the form owner/name.
     *
     * @param value the name
     * @return value
     * @throws NullPointerException if value is null
     * @throws IllegalArgumentException if value does not have that form
     * @requires true
     * @ensures the result contains exactly one slash and no space
     */
    public static String repository(String value) {
        Objects.requireNonNull(value, "repo");
        if (!REPOSITORY.matcher(value).matches()) {
            throw new IllegalArgumentException("Repository name must look like owner/name");
        }
        return value;
    }
}
