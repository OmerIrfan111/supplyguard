package io.supplyguard.notifier;

import io.supplyguard.core.Channel;
import io.supplyguard.core.Checks;
import io.supplyguard.core.TextSanitizer;
import io.supplyguard.github.GitHubClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Sends alerts as issues in a private alert repository (FR-17). One issue per de-duplication key: a
 * repeat becomes a comment, found by a hidden marker. The message text is cleaned, so only the
 * configured people are mentioned and the only working links are those to a GitHub issue or pull
 * request, such as the ticket the alert is about. Immutable; thread-safe if the client is.
 */
public final class GitHubIssueNotifier implements Notifier {
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})");
    private static final Pattern DEFANGED_TICKET =
            Pattern.compile(
                    "https\\[:]//(github\\.com/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/(?:issues|pull)/\\d{1,9})"
                            + "(?![\\w/#?-])");
    private static final int MAX_BODY = 8_000;

    private final GitHubClient github;
    private final String repo;
    private final List<String> mentions;

    /**
     * Creates the notifier.
     *
     * @param github GitHub access
     * @param repo alert repository as owner/name
     * @param mentions GitHub logins to mention, without @
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if repo is not owner/name or a login is invalid
     * @requires true
     * @ensures nothing is sent yet
     */
    public GitHubIssueNotifier(GitHubClient github, String repo, List<String> mentions) {
        this.github = Objects.requireNonNull(github, "github");
        this.repo = Checks.repository(repo);
        for (String m : mentions) {
            if (!LOGIN.matcher(m).matches()) {
                throw new IllegalArgumentException("Invalid GitHub login: " + m);
            }
        }
        this.mentions = List.copyOf(mentions);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link Notifier}; channel is GITHUB
     * @ensures as stated by {@link Notifier}; at most one issue per de-duplication key
     */
    @Override
    public void send(Channel channel, Message message) {
        if (channel != Channel.GITHUB) {
            throw new IllegalArgumentException("GitHubIssueNotifier only sends to GITHUB");
        }
        String marker = "<!-- supplyguard:alert:" + hash(message.dedupKey()) + " -->";
        String text =
                DEFANGED_TICKET
                        .matcher(TextSanitizer.clean(message.body(), MAX_BODY))
                        .replaceAll("https://$1");
        Optional<String> existing = github.findByMarker(repo, marker);
        if (existing.isPresent()) {
            github.comment(existing.get(), "Again: " + text);
            return;
        }
        StringBuilder body = new StringBuilder(text).append("\n\n");
        if (!mentions.isEmpty()) {
            body.append("cc ")
                    .append(String.join(" ", mentions.stream().map(m -> "@" + m).toList()))
                    .append("\n\n");
        }
        body.append(marker).append('\n');
        github.openIssue(
                repo,
                "[" + message.severity() + "] " + TextSanitizer.clean(message.subject(), 200),
                body.toString());
    }

    private static String hash(String s) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }
}
