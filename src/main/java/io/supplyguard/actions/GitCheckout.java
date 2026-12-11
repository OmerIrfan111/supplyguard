package io.supplyguard.actions;

import io.supplyguard.core.Checks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Clones one branch with git, shallowly. The token, when given, is passed to git through
 * environment configuration, never on the command line, so it does not show in process lists. Hooks
 * are disabled and no repository script runs.
 */
public final class GitCheckout implements Checkout {
    private static final Duration TIMEOUT = Duration.ofMinutes(5);

    private final Processes processes;
    private final Optional<String> token;
    private final Path root;

    /**
     * Creates the checkout.
     *
     * @param processes starts git
     * @param token GitHub token for private repositories
     * @param root directory under which workspaces are made
     * @throws NullPointerException if an argument is null
     * @requires root exists
     * @ensures nothing runs yet
     */
    public GitCheckout(Processes processes, Optional<String> token, Path root) {
        this.processes = Objects.requireNonNull(processes, "processes");
        this.token = Objects.requireNonNull(token, "token");
        this.root = Objects.requireNonNull(root, "root");
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Checkout}
     * @ensures as stated by {@link Checkout}; hooks are disabled
     */
    @Override
    public Path checkout(String repo, String branch) throws IOException {
        Checks.repository(repo);
        if (branch.startsWith("-")) {
            throw new IllegalArgumentException("Invalid branch name");
        }
        Path dir = Files.createTempDirectory(root, "ws");
        Map<String, String> env = new HashMap<>();
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GIT_CONFIG_NOSYSTEM", "1");
        int n = 0;
        env.put("GIT_CONFIG_KEY_" + n, "core.hooksPath");
        env.put("GIT_CONFIG_VALUE_" + n++, "/dev/null");
        if (token.isPresent()) {
            String basic =
                    Base64.getEncoder()
                            .encodeToString(
                                    ("x-access-token:" + token.get())
                                            .getBytes(StandardCharsets.UTF_8));
            env.put("GIT_CONFIG_KEY_" + n, "http.https://github.com/.extraheader");
            env.put("GIT_CONFIG_VALUE_" + n++, "AUTHORIZATION: basic " + basic);
        }
        env.put("GIT_CONFIG_COUNT", Integer.toString(n));
        Processes.Result r =
                processes.run(
                        List.of(
                                "git",
                                "clone",
                                "--depth=1",
                                "--single-branch",
                                "--no-tags",
                                "--branch",
                                branch,
                                "https://github.com/" + repo + ".git",
                                dir.toString()),
                        root,
                        env,
                        TIMEOUT);
        if (r.exitCode() != 0) {
            throw new IOException("git clone failed with status " + r.exitCode());
        }
        return dir;
    }
}
