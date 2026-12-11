package io.supplyguard.actions;

import java.io.IOException;
import java.nio.file.Path;

/** Makes a local copy of a branch so its tests can run. */
@FunctionalInterface
public interface Checkout {
    /**
     * Copies a branch into a new directory.
     *
     * @param repo repository as owner/name
     * @param branch branch to copy
     * @return a new directory holding the branch's files; the caller deletes it
     * @throws IOException if the copy fails
     * @requires the branch exists
     * @ensures no repository script is run
     */
    Path checkout(String repo, String branch) throws IOException;
}
