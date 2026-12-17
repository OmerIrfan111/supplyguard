package io.supplyguard.app;

import io.supplyguard.actions.Checkout;
import io.supplyguard.codescan.CodeFinding;
import io.supplyguard.codescan.CodeScanException;
import io.supplyguard.codescan.CodeScanner;
import io.supplyguard.store.CheckLog;
import io.supplyguard.store.CodeScans;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs code checks one at a time on a background thread (FR-24), so a slow check never holds up the
 * dependency analysis. Each check clones the default branch, scans it and deletes the clone.
 *
 * <p>Thread safety: thread-safe; {@link #request} may be called from any thread.
 */
final class CodeScanFlow implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(CodeScanFlow.class);

    private final Checkout checkout;
    private final CodeScanner scanner;
    private final CodeScans store;
    private final CheckLog log;
    private final ExecutorService worker;
    private volatile boolean closing;

    CodeScanFlow(Checkout checkout, CodeScanner scanner, CodeScans store, CheckLog log) {
        this.checkout = Objects.requireNonNull(checkout, "checkout");
        this.scanner = Objects.requireNonNull(scanner, "scanner");
        this.store = Objects.requireNonNull(store, "store");
        this.log = Objects.requireNonNull(log, "log");
        this.worker =
                Executors.newSingleThreadExecutor(
                        r -> {
                            Thread t = new Thread(r, "supplyguard-code-scan");
                            t.setDaemon(true);
                            return t;
                        });
    }

    /**
     * Queues a check of a repository's branch at a commit, unless one is already running for it.
     *
     * @return true if a check was queued
     */
    boolean request(String repo, String branch, String head) {
        if (!store.start(repo, head)) {
            return false;
        }
        worker.execute(() -> run(repo, branch, head));
        return true;
    }

    private void run(String repo, String branch, String head) {
        Path dir = null;
        try {
            dir = checkout.checkout(repo, branch);
            List<CodeFinding> found = scanner.scan(dir);
            store.finish(repo, found);
            log.record(
                    repo,
                    CheckLog.Kind.CODE,
                    Optional.of(head),
                    true,
                    found.size(),
                    found.isEmpty()
                            ? "No risky code found"
                            : found.size()
                                    + (found.size() == 1 ? " risky place" : " risky places")
                                    + " found in its code");
            LOG.info("Code check of {}: {} findings", repo, found.size());
        } catch (CodeScanException e) {
            failed(repo, head, e.getMessage());
        } catch (IOException e) {
            failed(repo, head, "SupplyGuard could not download the code of " + repo + ".");
        } catch (RuntimeException e) {
            LOG.warn("Code check of {} failed: {}", repo, e.toString());
            failed(repo, head, "The code check failed. Press Scan now to try again.");
        } finally {
            if (dir != null) {
                deleteQuietly(dir);
            }
        }
    }

    private void failed(String repo, String head, String why) {
        if (closing) {
            // Interrupted by the stop, not a real failure: the next start does the check again.
            return;
        }
        store.fail(repo, why);
        log.record(repo, CheckLog.Kind.CODE, Optional.of(head), false, 0, why);
    }

    /** Waits for queued checks; for tests. */
    boolean awaitIdle(Duration timeout) throws InterruptedException {
        java.util.concurrent.Future<?> marker = worker.submit(() -> {});
        try {
            marker.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException e) {
            return false;
        }
    }

    @Override
    public void close() {
        closing = true;
        worker.shutdownNow();
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder())
                    .forEach(
                            p -> {
                                try {
                                    p.toFile().setWritable(true);
                                    Files.deleteIfExists(p);
                                } catch (IOException e) {
                                    // A leftover temporary file is harmless.
                                }
                            });
        } catch (IOException e) {
            // A leftover temporary folder is harmless.
        }
    }
}
