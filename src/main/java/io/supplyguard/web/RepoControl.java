package io.supplyguard.web;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ServiceException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What the dashboard may change (FR-21): connect a repository, scan one now, or disconnect one.
 * Only the running service offers it; a dashboard over a database file alone is read-only.
 *
 * <p>Implementations must be thread-safe: requests run on many threads.
 */
public interface RepoControl {
    /**
     * What connecting found.
     *
     * @param repo owner/name
     * @param defaultBranch its default branch
     * @param manifests the dependency files found
     * @param queued whether a first scan was queued
     */
    record Connected(String repo, String defaultBranch, List<String> manifests, boolean queued) {
        /**
         * Validates and copies.
         *
         * @param repo owner/name
         * @param defaultBranch its default branch
         * @param manifests the dependency files found
         * @param queued whether a first scan was queued
         * @throws NullPointerException if an argument is null
         * @requires true
         * @ensures manifests cannot be modified
         */
        public Connected {
            Objects.requireNonNull(repo, "repo");
            Objects.requireNonNull(defaultBranch, "defaultBranch");
            manifests = List.copyOf(manifests);
        }
    }

    /**
     * Starts watching a repository and queues its first scan.
     *
     * @param repo owner/name, untrusted
     * @param test how its tests run, or empty for the usual ones
     * @return what was found
     * @throws IllegalArgumentException with a message for the user if it cannot be connected
     * @throws ServiceException if GitHub cannot be asked now
     * @requires no argument is null
     * @ensures on success the repository is watched
     */
    Connected connect(String repo, Optional<AppConfig.TestSettings> test);

    /**
     * Queues a fresh scan of a watched repository.
     *
     * @param repo owner/name, untrusted
     * @return true if a scan was queued
     * @throws IllegalArgumentException with a message for the user if it cannot be scanned
     * @throws ServiceException if GitHub cannot be asked now
     * @requires repo is not null
     * @ensures on success one new event is queued
     */
    boolean scan(String repo);

    /**
     * Stops watching a repository connected from the dashboard.
     *
     * @param repo owner/name, untrusted
     * @return true if it was removed; false if not watched or listed in the configuration file
     * @throws IllegalArgumentException if the name is invalid
     * @requires repo is not null
     * @ensures a dashboard repository named repo is no longer watched
     */
    boolean disconnect(String repo);

    /**
     * Names the channels alerts can be delivered to now, such as GITHUB or SLACK. Alerts for any
     * other channel wait in the outbox until it is set up.
     *
     * @return the set-up channels; empty by default
     * @requires true
     * @ensures nothing is mutated
     */
    default List<String> alertChannels() {
        return List.of();
    }
}
