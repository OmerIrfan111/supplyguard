package io.supplyguard.core;

import java.util.Objects;
import java.util.Optional;

/**
 * One package a project depends on. Immutable.
 *
 * @param ecosystem where the package comes from
 * @param name package name
 * @param version exact version in use
 * @param direct whether the project names it itself
 * @param parent the package that brought in a transitive dependency
 */
public record Dependency(
        Ecosystem ecosystem, String name, String version, boolean direct, Optional<String> parent) {
    /**
     * Validates.
     *
     * @param ecosystem where the package comes from
     * @param name package name
     * @param version exact version in use
     * @param direct whether the project names it itself
     * @param parent the package that brought it in
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if name or version is blank, or parent is present exactly
     *     when direct is true
     * @requires true
     * @ensures parent() is present if and only if direct() is false
     */
    public Dependency {
        Objects.requireNonNull(ecosystem, "ecosystem");
        Checks.text(name, "name");
        Checks.text(version, "version");
        if (direct == parent.isPresent()) {
            throw new IllegalArgumentException("Only a transitive dependency has a parent");
        }
    }
}
