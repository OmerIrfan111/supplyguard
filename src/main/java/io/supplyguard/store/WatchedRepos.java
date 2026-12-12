package io.supplyguard.store;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Checks;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The repositories SupplyGuard watches: those listed in the configuration file and those connected
 * from the dashboard (FR-21). It also remembers, per repository, the last commit seen on the
 * default branch, so the service can notice new commits by asking GitHub instead of waiting for a
 * webhook.
 *
 * <p>Abstraction function: AF(table watched_repos) = a map from repository name to where it came
 * from, when it was added, its test settings, and the result of the last check of its default
 * branch.
 *
 * <p>Rep invariant: every name passes {@link Checks#repository}; source is config or dashboard; a
 * test setting is either fully present (image, install and run all non-blank) or absent.
 *
 * <p>Safety from rep exposure: only immutable records are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held; a change of
 * several rows runs in one transaction.
 */
public final class WatchedRepos {
    /** Where a watched repository came from. */
    public enum Source {
        /** Listed in the configuration file; removed by editing the file. */
        CONFIG,
        /** Connected from the dashboard; can be disconnected there. */
        DASHBOARD
    }

    /**
     * One watched repository.
     *
     * @param name owner/name
     * @param source where it came from
     * @param addedAt when it was first watched
     * @param test how its tests run, if known
     * @param lastHead the default branch commit seen at the last successful check
     * @param lastChecked when it was last checked
     * @param lastError why the last check failed, if it did
     */
    public record Watched(
            String name,
            Source source,
            Instant addedAt,
            Optional<AppConfig.TestSettings> test,
            Optional<String> lastHead,
            Optional<Instant> lastChecked,
            Optional<String> lastError) {
        /**
         * Validates.
         *
         * @param name owner/name
         * @param source where it came from
         * @param addedAt when it was first watched
         * @param test how its tests run, if known
         * @param lastHead the commit seen at the last successful check
         * @param lastChecked when it was last checked
         * @param lastError why the last check failed
         * @throws NullPointerException if an argument is null
         * @throws IllegalArgumentException if name is not owner/name
         * @requires true
         * @ensures the record is immutable
         */
        public Watched {
            Checks.repository(name);
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(addedAt, "addedAt");
            Objects.requireNonNull(test, "test");
            Objects.requireNonNull(lastHead, "lastHead");
            Objects.requireNonNull(lastChecked, "lastChecked");
            Objects.requireNonNull(lastError, "lastError");
        }
    }

    private static final String COLUMNS =
            "name,source,added_at,test_image,test_install,test_run,last_head,last_checked,last_error";

    private final Database db;

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public WatchedRepos(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Makes the configuration file's repositories watched: adds the new ones, updates the test
     * settings of those already there, and stops watching config repositories no longer listed. A
     * repository connected from the dashboard that the file now lists becomes a config one.
     *
     * @param repos the repositories in the configuration file
     * @throws NullPointerException if repos is null
     * @throws IllegalArgumentException if a test setting has a blank part
     * @requires true
     * @ensures the config rows equal repos; dashboard rows not in repos are unchanged; committed
     *     before return
     */
    public void syncConfig(List<AppConfig.Repo> repos) {
        List<AppConfig.Repo> copy = List.copyOf(repos);
        copy.forEach(r -> checkTest(r.test()));
        Set<String> names = new HashSet<>();
        copy.forEach(r -> names.add(r.name()));
        db.inTransaction(
                c -> {
                    for (Watched w : list(c)) {
                        if (w.source() == Source.CONFIG && !names.contains(w.name())) {
                            try (PreparedStatement ps =
                                    c.prepareStatement("DELETE FROM watched_repos WHERE name=?")) {
                                ps.setString(1, w.name());
                                ps.executeUpdate();
                            }
                        }
                    }
                    for (AppConfig.Repo r : copy) {
                        try (PreparedStatement ps =
                                c.prepareStatement(
                                        "INSERT INTO watched_repos(name,source,added_at,test_image,"
                                                + "test_install,test_run) VALUES(?,'config',?,?,?,?)"
                                                + " ON CONFLICT(name) DO UPDATE SET source='config',"
                                                + " test_image=excluded.test_image,"
                                                + " test_install=excluded.test_install,"
                                                + " test_run=excluded.test_run")) {
                            ps.setString(1, r.name());
                            ps.setLong(2, db.now().toEpochMilli());
                            bindTest(ps, 3, r.test());
                            ps.executeUpdate();
                        }
                    }
                    assert checkRep(c);
                    return null;
                });
    }

    /**
     * Starts watching a repository connected from the dashboard.
     *
     * @param name owner/name
     * @param test how its tests run, if known
     * @return true if it was added, false if it was already watched (nothing changes then)
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if name is not owner/name or a test setting is blank
     * @requires true
     * @ensures contains(name); committed before return
     */
    public boolean add(String name, Optional<AppConfig.TestSettings> test) {
        Checks.repository(name);
        checkTest(test);
        return db.inTransaction(
                c -> {
                    int n;
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT INTO watched_repos(name,source,added_at,test_image,"
                                            + "test_install,test_run) VALUES(?,'dashboard',?,?,?,?)"
                                            + " ON CONFLICT(name) DO NOTHING")) {
                        ps.setString(1, name);
                        ps.setLong(2, db.now().toEpochMilli());
                        bindTest(ps, 3, test);
                        n = ps.executeUpdate();
                    }
                    assert checkRep(c);
                    return n == 1;
                });
    }

    /**
     * Stops watching a repository connected from the dashboard. Its history stays in the audit log.
     *
     * @param name owner/name
     * @return true if it was removed; false if it was not watched or comes from the configuration
     *     file
     * @throws IllegalArgumentException if name is not owner/name
     * @requires name is not null
     * @ensures a dashboard repository named name is no longer watched; config ones are unchanged
     */
    public boolean remove(String name) {
        Checks.repository(name);
        return db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "DELETE FROM watched_repos WHERE name=? AND source='dashboard'")) {
                        ps.setString(1, name);
                        return ps.executeUpdate() == 1;
                    }
                });
    }

    /**
     * Records the result of checking a repository's default branch.
     *
     * @param name owner/name
     * @param head the commit found, or empty if the check failed
     * @param error why the check failed, or empty if it worked
     * @throws IllegalArgumentException if name is not owner/name, or head and error are both
     *     present or both empty
     * @requires no argument is null
     * @ensures a watched repository's lastChecked is now; on success lastHead is head and lastError
     *     is cleared, on failure lastHead is kept; an unwatched name changes nothing
     */
    public void recordCheck(String name, Optional<String> head, Optional<String> error) {
        Checks.repository(name);
        if (head.isPresent() == error.isPresent()) {
            throw new IllegalArgumentException("Give either a commit or an error");
        }
        db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "UPDATE watched_repos SET last_checked=?,"
                                            + " last_head=COALESCE(?, last_head), last_error=?"
                                            + " WHERE name=?")) {
                        ps.setLong(1, db.now().toEpochMilli());
                        ps.setString(2, head.orElse(null));
                        ps.setString(
                                3,
                                error.map(e -> e.length() > 300 ? e.substring(0, 300) : e)
                                        .orElse(null));
                        ps.setString(4, name);
                        ps.executeUpdate();
                    }
                    return null;
                });
    }

    /**
     * Reads one watched repository.
     *
     * @param name owner/name
     * @return it, or empty if it is not watched
     * @throws IllegalArgumentException if name is not owner/name
     * @requires name is not null
     * @ensures nothing is mutated
     */
    public Optional<Watched> get(String name) {
        Checks.repository(name);
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "SELECT " + COLUMNS + " FROM watched_repos WHERE name=?")) {
                        ps.setString(1, name);
                        try (ResultSet rs = ps.executeQuery()) {
                            return rs.next() ? Optional.of(row(rs)) : Optional.empty();
                        }
                    }
                });
    }

    /**
     * Tells whether a repository is watched. Accepts any text, so untrusted names can be checked.
     *
     * @param name possibly owner/name
     * @return true if it is watched
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean contains(String name) {
        try {
            return name != null && get(name).isPresent();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Lists the watched repositories.
     *
     * @return them, by name
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Watched> list() {
        return db.locked(WatchedRepos::list);
    }

    private static List<Watched> list(Connection c) throws SQLException {
        List<Watched> out = new ArrayList<>();
        try (PreparedStatement ps =
                        c.prepareStatement(
                                "SELECT " + COLUMNS + " FROM watched_repos ORDER BY name");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(row(rs));
            }
        }
        return List.copyOf(out);
    }

    private static Watched row(ResultSet rs) throws SQLException {
        String image = rs.getString(4);
        Optional<AppConfig.TestSettings> test =
                image == null
                        ? Optional.empty()
                        : Optional.of(
                                new AppConfig.TestSettings(
                                        image, rs.getString(5), rs.getString(6)));
        long checked = rs.getLong(8);
        Optional<Instant> lastChecked =
                rs.wasNull() ? Optional.empty() : Optional.of(Instant.ofEpochMilli(checked));
        return new Watched(
                rs.getString(1),
                Source.valueOf(rs.getString(2).toUpperCase(Locale.ROOT)),
                Instant.ofEpochMilli(rs.getLong(3)),
                test,
                Optional.ofNullable(rs.getString(7)),
                lastChecked,
                Optional.ofNullable(rs.getString(9)));
    }

    private static void checkTest(Optional<AppConfig.TestSettings> test) {
        Objects.requireNonNull(test, "test");
        test.ifPresent(
                t -> {
                    Checks.text(t.image(), "test image");
                    Checks.text(t.install(), "test install command");
                    Checks.text(t.run(), "test run command");
                });
    }

    private static void bindTest(
            PreparedStatement ps, int first, Optional<AppConfig.TestSettings> test)
            throws SQLException {
        if (test.isPresent()) {
            ps.setString(first, test.get().image());
            ps.setString(first + 1, test.get().install());
            ps.setString(first + 2, test.get().run());
        } else {
            for (int i = 0; i < 3; i++) {
                ps.setNull(first + i, Types.VARCHAR);
            }
        }
    }

    private static boolean checkRep(Connection c) throws SQLException {
        try (PreparedStatement ps =
                        c.prepareStatement(
                                "SELECT COUNT(*) FROM watched_repos WHERE source NOT IN"
                                        + "('config','dashboard') OR ((test_image IS NULL)"
                                        + " <> (test_run IS NULL)) OR ((test_image IS NULL)"
                                        + " <> (test_install IS NULL))");
                ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getLong(1) == 0;
        }
    }
}
