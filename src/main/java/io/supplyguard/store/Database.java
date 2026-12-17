package io.supplyguard.store;

import io.supplyguard.core.ServiceException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The one SQLite file that holds the queue, the action ledger and the audit log, opened in WAL
 * mode. Every database operation of the program goes through the single guarded path of this class.
 *
 * <p>Thread safety: one connection guarded by one fair {@link ReentrantLock}. Every operation runs
 * with the lock held, and a write runs in a {@code BEGIN IMMEDIATE} transaction that is rolled back
 * on any failure, including a failed assertion. This is the last lock in the lock order (grid, then
 * database), so no code holding it ever waits for another lock.
 */
public final class Database implements AutoCloseable {
    /** A piece of work on the connection. */
    @FunctionalInterface
    interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private static final List<String> SCHEMA =
            List.of(
                    "CREATE TABLE IF NOT EXISTS events("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT, dedup_key TEXT NOT NULL UNIQUE,"
                            + " type TEXT NOT NULL, repo TEXT NOT NULL, payload TEXT NOT NULL,"
                            + " status TEXT NOT NULL CHECK(status IN('queued','leased','done','dead')),"
                            + " attempts INTEGER NOT NULL DEFAULT 0, lease_owner TEXT, lease_until INTEGER,"
                            + " next_try_at INTEGER NOT NULL DEFAULT 0, last_error TEXT)",
                    // BUG-4: without these, EventQueue.claim re-scanned the finished events for
                    // every waiting one while holding the lock, so the service slowed as the
                    // table grew. They also serve the status counts.
                    "CREATE INDEX IF NOT EXISTS events_by_status ON events(status, id)",
                    "CREATE INDEX IF NOT EXISTS events_by_repo_status ON events(repo, status, id)",
                    // BUG-5: EventQueue.checkRep runs before and after every queue call; with
                    // this index its attempts check looks up two ranges instead of reading every
                    // stored event.
                    "CREATE INDEX IF NOT EXISTS events_by_attempts ON events(attempts)",
                    "CREATE TABLE IF NOT EXISTS actions("
                            + "action_key TEXT PRIMARY KEY, type TEXT NOT NULL,"
                            + " state TEXT NOT NULL CHECK(state IN('started','done')), external_url TEXT)",
                    "CREATE TABLE IF NOT EXISTS audit("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL,"
                            + " event_id TEXT NOT NULL, repo TEXT NOT NULL, finding_id TEXT NOT NULL,"
                            + " input_json TEXT NOT NULL, policy_hash TEXT NOT NULL, rule_lines TEXT NOT NULL,"
                            + " llm_proposal TEXT, action TEXT NOT NULL, outcome TEXT NOT NULL,"
                            + " detail TEXT NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS policy_versions("
                            + "seq INTEGER PRIMARY KEY AUTOINCREMENT, hash TEXT NOT NULL,"
                            + " text TEXT NOT NULL, activated_at INTEGER NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS feed_watermarks("
                            + "feed TEXT PRIMARY KEY, updated_at INTEGER NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS outbox("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT, dedup_key TEXT NOT NULL UNIQUE,"
                            + " channel TEXT NOT NULL, severity TEXT NOT NULL, subject TEXT NOT NULL,"
                            + " body TEXT NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,"
                            + " next_try_at INTEGER NOT NULL DEFAULT 0, sent_at INTEGER, last_error TEXT)",
                    "CREATE TABLE IF NOT EXISTS reports("
                            + "report_date TEXT PRIMARY KEY, created_at INTEGER NOT NULL)",
                    "CREATE TRIGGER IF NOT EXISTS audit_no_update BEFORE UPDATE ON audit"
                            + " BEGIN SELECT RAISE(ABORT, 'audit rows are append-only'); END",
                    "CREATE TRIGGER IF NOT EXISTS audit_no_delete BEFORE DELETE ON audit"
                            + " BEGIN SELECT RAISE(ABORT, 'audit rows are append-only'); END",
                    // FR-21: repositories from the configuration file and from the dashboard,
                    // with the last default-branch commit seen, so new commits are noticed
                    // without a webhook.
                    "CREATE TABLE IF NOT EXISTS watched_repos("
                            + "name TEXT PRIMARY KEY,"
                            + " source TEXT NOT NULL CHECK(source IN('config','dashboard')),"
                            + " added_at INTEGER NOT NULL, test_image TEXT, test_install TEXT,"
                            + " test_run TEXT, last_head TEXT, last_checked INTEGER, last_error TEXT)",
                    // FR-21: the repositories view reads one scan's rows by event id.
                    "CREATE INDEX IF NOT EXISTS audit_by_event ON audit(event_id)",
                    // FR-22: the latest check of each repository's own code, one row each.
                    "CREATE TABLE IF NOT EXISTS code_scans("
                            + "repo TEXT PRIMARY KEY, head TEXT NOT NULL,"
                            + " status TEXT NOT NULL CHECK(status IN('running','done','failed')),"
                            + " started_at INTEGER NOT NULL, finished_at INTEGER, error TEXT,"
                            + " findings TEXT NOT NULL DEFAULT '[]')",
                    // The History page's list of checks: one row per finished library or code
                    // check, so the history shows checks that found nothing to decide.
                    "CREATE TABLE IF NOT EXISTS check_log("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL,"
                            + " repo TEXT NOT NULL,"
                            + " kind TEXT NOT NULL CHECK(kind IN('library','code')),"
                            + " commit_id TEXT, ok INTEGER NOT NULL CHECK(ok IN(0,1)),"
                            + " problems INTEGER NOT NULL CHECK(problems >= 0),"
                            + " detail TEXT NOT NULL)",
                    "CREATE INDEX IF NOT EXISTS check_log_by_repo ON check_log(repo, id)",
                    "CREATE TRIGGER IF NOT EXISTS check_log_no_update BEFORE UPDATE ON check_log"
                            + " BEGIN SELECT RAISE(ABORT, 'check_log rows are append-only'); END",
                    "CREATE TRIGGER IF NOT EXISTS check_log_no_delete BEFORE DELETE ON check_log"
                            + " BEGIN SELECT RAISE(ABORT, 'check_log rows are append-only'); END");

    private final Connection connection;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock(true);

    private Database(Connection connection, Clock clock) {
        this.connection = connection;
        this.clock = clock;
    }

    /**
     * Opens the database, creating the file and tables if they do not exist.
     *
     * @param file location of the SQLite file
     * @param clock source of the current time, so tests can move it
     * @return an open database
     * @throws NullPointerException if an argument is null
     * @throws ServiceException if the file cannot be opened or the tables cannot be created
     * @requires the folder of file exists
     * @ensures the tables and the event indexes exist, and the audit table and the check history
     *     refuse updates and deletes
     */
    public static Database open(Path file, Clock clock) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(clock, "clock");
        try {
            Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA busy_timeout=5000");
                // With WAL, NORMAL survives an application crash; only a power cut can lose the
                // last commits.
                s.execute("PRAGMA synchronous=NORMAL");
                for (String ddl : SCHEMA) {
                    s.execute(ddl);
                }
            }
            return new Database(c, clock);
        } catch (SQLException e) {
            throw new ServiceException("Cannot open the database: " + e.getMessage(), e);
        }
    }

    Instant now() {
        return clock.instant();
    }

    <T> T locked(SqlWork<T> work) {
        lock.lock();
        try {
            return work.run(connection);
        } catch (SQLException e) {
            throw new ServiceException("Database error: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }

    <T> T inTransaction(SqlWork<T> work) {
        return locked(
                c -> {
                    try (Statement s = c.createStatement()) {
                        s.execute("BEGIN IMMEDIATE");
                    }
                    try {
                        T result = work.run(c);
                        try (Statement s = c.createStatement()) {
                            s.execute("COMMIT");
                        }
                        return result;
                    } catch (Throwable t) {
                        try (Statement s = c.createStatement()) {
                            s.execute("ROLLBACK");
                        } catch (SQLException ignored) {
                            // the original failure is the one to report
                        }
                        throw t;
                    }
                });
    }

    /** Runs one statement as it is. Only tests use it, to corrupt state on purpose. */
    void executeRaw(String sql) {
        locked(
                c -> {
                    try (Statement s = c.createStatement()) {
                        s.execute(sql);
                    }
                    return null;
                });
    }

    /**
     * Closes the connection. Unfinished work stays in the file.
     *
     * @requires true
     * @ensures the connection is closed; calling it again has no effect
     */
    @Override
    public void close() {
        lock.lock();
        try {
            connection.close();
        } catch (SQLException e) {
            throw new ServiceException("Cannot close the database: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }
}
