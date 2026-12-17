package io.supplyguard.actions;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Ecosystem;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Runs a repository's tests in a throw-away Docker container (FR-14, NFR-3, T7.9).
 *
 * <p>Two containers run in turn over the checked-out workspace. The install step has network
 * access, so packages can be downloaded, but install scripts are disabled by the default commands.
 * The test step has no network at all. Both drop every Linux capability, forbid privilege
 * escalation, and are limited in memory, CPU and process count. No environment variable is passed,
 * so the tested code never sees a SupplyGuard secret. On a time limit the container is killed by
 * name.
 */
public final class DockerTestRunner implements TestRunner {
    /**
     * The default images, pinned by digest so every run uses the same content; Docker refuses an
     * image with any other. Change the tag and digest together.
     */
    public static final String PYTHON_IMAGE =
            "python:3.12-slim"
                    + "@sha256:5b5fe805d367f8f5a359ded6ab2652b7f9a206453ee6ee789c0045ba6ec15016";

    /** The Node.js image used when an npm repository is connected without test settings. */
    public static final String NODE_IMAGE =
            "node:22@sha256:a9d1a8d55c021ed343f07bf360b214da01a663c00e1ea1ab925e64b296611a31";

    /** The smaller Node.js image used when a repository has no stored test settings. */
    public static final String NODE_ALPINE_IMAGE =
            "node:22-alpine"
                    + "@sha256:2dcba0c1231f6aeb65339ab6c76a46f4c1e5f697de5a48243abdcbf50edbc498";

    private static final int OUTPUT_CHARS = 4_000;

    private final Processes processes;
    private final Duration installTimeout;
    private final Duration testTimeout;

    /**
     * Creates the runner.
     *
     * @param processes starts docker
     * @param installTimeout longest install step
     * @param testTimeout longest test step
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if a timeout is not positive
     * @requires true
     * @ensures nothing runs yet
     */
    public DockerTestRunner(Processes processes, Duration installTimeout, Duration testTimeout) {
        this.processes = Objects.requireNonNull(processes, "processes");
        if (installTimeout.isNegative()
                || installTimeout.isZero()
                || testTimeout.isNegative()
                || testTimeout.isZero()) {
            throw new IllegalArgumentException("Timeouts must be positive");
        }
        this.installTimeout = installTimeout;
        this.testTimeout = testTimeout;
    }

    /**
     * Gives the default image and commands for an ecosystem.
     *
     * @param ecosystem NPM or PYPI
     * @return settings whose install step runs no package script
     * @requires ecosystem is not null
     * @ensures npm installs with --ignore-scripts; pip installs wheels only, so no setup.py runs
     */
    public static AppConfig.TestSettings defaults(Ecosystem ecosystem) {
        return switch (ecosystem) {
            case NPM ->
                    new AppConfig.TestSettings(
                            NODE_ALPINE_IMAGE,
                            "npm install --ignore-scripts --no-audit --no-fund",
                            "npm test");
            case PYPI ->
                    new AppConfig.TestSettings(
                            PYTHON_IMAGE,
                            "pip install --no-input --only-binary=:all: --target /work/.deps -r requirements.txt pytest",
                            "PYTHONPATH=/work/.deps python -m pytest -q");
        };
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link TestRunner}
     * @ensures as stated by {@link TestRunner}; no environment variable reaches the container
     */
    @Override
    public TestResult run(Path workspace, AppConfig.TestSettings settings) {
        long start = System.nanoTime();
        Processes.Result install =
                step(workspace, settings, settings.install(), true, installTimeout);
        if (install.timedOut() || install.exitCode() != 0) {
            return new TestResult(
                    install.exitCode() == 0 ? 1 : install.exitCode(),
                    install.timedOut(),
                    "install failed: " + tail(install.output()),
                    elapsed(start));
        }
        Processes.Result test = step(workspace, settings, settings.run(), false, testTimeout);
        return new TestResult(
                test.exitCode(), test.timedOut(), tail(test.output()), elapsed(start));
    }

    private Processes.Result step(
            Path workspace,
            AppConfig.TestSettings s,
            String command,
            boolean network,
            Duration timeout) {
        String name = "supplyguard-" + UUID.randomUUID();
        List<String> args = new ArrayList<>();
        args.add("docker");
        args.add("run");
        args.add("--rm");
        args.add("--name=" + name);
        if (!network) {
            args.add("--network=none");
        }
        args.add("--cap-drop=ALL");
        args.add("--security-opt=no-new-privileges");
        args.add("--memory=2g");
        args.add("--cpus=2");
        args.add("--pids-limit=512");
        args.add("--volume=" + workspace.toAbsolutePath() + ":/work");
        args.add("--workdir=/work");
        args.add(s.image());
        args.add("sh");
        args.add("-c");
        args.add(command);
        Processes.Result r = processes.run(args, workspace, Map.of(), timeout);
        if (r.timedOut()) {
            processes.run(
                    List.of("docker", "kill", name), workspace, Map.of(), Duration.ofSeconds(30));
        }
        return r;
    }

    private static String tail(String output) {
        return output.length() <= OUTPUT_CHARS
                ? output
                : output.substring(output.length() - OUTPUT_CHARS);
    }

    private static Duration elapsed(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }
}
