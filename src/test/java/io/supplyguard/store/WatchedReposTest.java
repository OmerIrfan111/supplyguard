package io.supplyguard.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.AppConfig;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-21. Partitions. add: new name, repeated name, name already from config, invalid name, blank
 * test part; remove: dashboard repo, config repo, unknown repo; syncConfig: new config repo, config
 * repo dropped from the file, dashboard repo now listed in the file, changed test settings;
 * recordCheck: success, failure after a success (head kept), unwatched name, both or neither of
 * head and error; contains: watched, unwatched, untrusted text. Boundary values: empty table; an
 * error message longer than 300 characters.
 */
@Tag("blackbox")
class WatchedReposTest {
    private static final Instant T0 = Instant.parse("2026-12-12T10:00:00Z");
    private static final AppConfig.TestSettings PY =
            new AppConfig.TestSettings(
                    "python:3.12-slim", "pip install -r requirements.txt", "pytest");

    @TempDir Path dir;
    private Database db;
    private WatchedRepos repos;

    @BeforeEach
    void open() {
        db = Database.open(dir.resolve("sg.db"), Clock.fixed(T0, ZoneOffset.UTC));
        repos = new WatchedRepos(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void fr21_anEmptyStoreWatchesNothing() {
        assertEquals(List.of(), repos.list());
        assertFalse(repos.contains("me/demo"));
    }

    @Test
    void fr21_aConnectedRepositoryIsStoredOnce() {
        assertTrue(repos.add("me/demo", Optional.of(PY)));
        assertFalse(repos.add("me/demo", Optional.empty()));
        WatchedRepos.Watched w = repos.get("me/demo").orElseThrow();
        assertEquals(WatchedRepos.Source.DASHBOARD, w.source());
        assertEquals(T0, w.addedAt());
        assertEquals(Optional.of(PY), w.test(), "the second add changed nothing");
        assertEquals(Optional.empty(), w.lastHead());
        assertEquals(Optional.empty(), w.lastChecked());
    }

    @Test
    void fr21_invalidInputIsRefusedBeforeAnythingIsStored() {
        assertThrows(
                IllegalArgumentException.class, () -> repos.add("not a repo", Optional.empty()));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        repos.add(
                                "me/demo",
                                Optional.of(new AppConfig.TestSettings("img", " ", "x"))));
        assertEquals(List.of(), repos.list());
        assertFalse(repos.contains("../../etc"));
        assertFalse(repos.contains(null));
    }

    @Test
    void fr21_onlyDashboardRepositoriesCanBeRemoved() {
        repos.syncConfig(List.of(new AppConfig.Repo("me/config", Optional.empty())));
        repos.add("me/dash", Optional.empty());
        assertFalse(repos.remove("me/config"), "edit the file to stop watching a config repo");
        assertTrue(repos.remove("me/dash"));
        assertFalse(repos.remove("me/dash"));
        assertFalse(repos.remove("me/unknown"));
        assertEquals(
                List.of("me/config"),
                repos.list().stream().map(WatchedRepos.Watched::name).toList());
    }

    @Test
    void fr21_syncConfigFollowsTheFileAndKeepsDashboardRepositories() {
        repos.syncConfig(
                List.of(
                        new AppConfig.Repo("me/a", Optional.empty()),
                        new AppConfig.Repo("me/b", Optional.of(PY))));
        repos.add("me/dash", Optional.empty());
        repos.add("me/later", Optional.empty());
        AppConfig.TestSettings node = new AppConfig.TestSettings("node:22", "npm ci", "npm test");
        repos.syncConfig(
                List.of(
                        new AppConfig.Repo("me/b", Optional.of(node)),
                        new AppConfig.Repo("me/later", Optional.empty())));
        assertEquals(
                List.of("me/b", "me/dash", "me/later"),
                repos.list().stream().map(WatchedRepos.Watched::name).toList(),
                "me/a left the file, so it is no longer watched");
        assertEquals(Optional.of(node), repos.get("me/b").orElseThrow().test());
        assertEquals(WatchedRepos.Source.CONFIG, repos.get("me/later").orElseThrow().source());
        assertEquals(WatchedRepos.Source.DASHBOARD, repos.get("me/dash").orElseThrow().source());
    }

    @Test
    void fr21_aFailedCheckKeepsTheLastCommitSeen() {
        repos.add("me/demo", Optional.empty());
        repos.recordCheck("me/demo", Optional.of("abc1234"), Optional.empty());
        WatchedRepos.Watched ok = repos.get("me/demo").orElseThrow();
        assertEquals(Optional.of("abc1234"), ok.lastHead());
        assertEquals(Optional.of(T0), ok.lastChecked());
        assertEquals(Optional.empty(), ok.lastError());

        repos.recordCheck("me/demo", Optional.empty(), Optional.of("x".repeat(400)));
        WatchedRepos.Watched failed = repos.get("me/demo").orElseThrow();
        assertEquals(Optional.of("abc1234"), failed.lastHead());
        assertEquals(300, failed.lastError().orElseThrow().length());

        repos.recordCheck("me/demo", Optional.of("def5678"), Optional.empty());
        assertEquals(Optional.empty(), repos.get("me/demo").orElseThrow().lastError());
    }

    @Test
    void fr21_recordCheckNeedsExactlyOneOfCommitAndError() {
        repos.add("me/demo", Optional.empty());
        assertThrows(
                IllegalArgumentException.class,
                () -> repos.recordCheck("me/demo", Optional.of("a1b2c3d"), Optional.of("e")));
        assertThrows(
                IllegalArgumentException.class,
                () -> repos.recordCheck("me/demo", Optional.empty(), Optional.empty()));
        repos.recordCheck("me/unknown", Optional.of("a1b2c3d"), Optional.empty());
        assertFalse(repos.contains("me/unknown"));
    }
}
