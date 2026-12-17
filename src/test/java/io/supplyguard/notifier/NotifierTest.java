package io.supplyguard.notifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.Channel;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.github.MockGitHub;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-17, FR-18, NFR-9. Partitions. Slack: 200, 429, 500, active text in the message, wrong address;
 * GitHub: first alert, same alert again, mentions, no alert repository.
 */
@Tag("blackbox")
class NotifierTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Message MSG =
            new Message(
                    "k1",
                    Severity.CRITICAL,
                    "Fix failed: pyyaml 5.3 in me/demo",
                    "Why: <b>reachable</b> & rule line 2 @everyone");

    @Test
    void fr18_slackPostsEscapedText() throws Exception {
        List<HttpTransport.Request> sent = new ArrayList<>();
        HttpTransport t =
                r -> {
                    sent.add(r);
                    return new HttpTransport.Response(200, Map.of(), "ok");
                };
        new SlackNotifier(t, URI.create("https://hooks.slack.com/services/T0/B0/x"))
                .send(Channel.SLACK, MSG);
        String text = JSON.readTree(sent.get(0).body().orElseThrow()).get("text").asText();
        assertTrue(text.contains("CRITICAL"));
        assertTrue(text.contains("&lt;b&gt;") && text.contains("&amp;"));
        assertFalse(text.contains("<b>"));
        assertFalse(sent.get(0).toString().contains("/services/"));
    }

    @Test
    void fr18_slackFailuresAreReported() {
        URI hook = URI.create("https://hooks.slack.com/services/T0/B0/x");
        HttpTransport limited =
                r -> new HttpTransport.Response(429, Map.of("Retry-After", List.of("9")), "");
        assertThrows(
                RateLimitedException.class,
                () -> new SlackNotifier(limited, hook).send(Channel.SLACK, MSG));
        HttpTransport down = r -> new HttpTransport.Response(500, Map.of(), "");
        assertThrows(
                ServiceException.class,
                () -> new SlackNotifier(down, hook).send(Channel.SLACK, MSG));
        assertThrows(
                IllegalArgumentException.class,
                () -> new SlackNotifier(down, URI.create("http://evil.example/x")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new SlackNotifier(down, hook).send(Channel.GITHUB, MSG));
    }

    @Test
    void fr17_githubAlertOpensOneIssueThenComments() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo("me/alerts", "main", Map.of());
        GitHubIssueNotifier n = new GitHubIssueNotifier(gh, "me/alerts", List.of("omer", "musa"));
        n.send(Channel.GITHUB, MSG);
        n.send(Channel.GITHUB, MSG);
        assertEquals(1, gh.issues().size());
        String body = gh.issueBody(gh.issues().get(0));
        assertTrue(body.contains("@omer") && body.contains("@musa"));
        assertFalse(body.contains("@everyone"));
        assertFalse(body.contains("<b>"));
        assertEquals(1, gh.comments(gh.issues().get(0)).size());
    }

    @Test
    void fr17_githubAlertNeedsARepository() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new GitHubIssueNotifier(new MockGitHub(), "", List.of()));
    }

    @Test
    void bug13_linksToOurOwnTicketsAndPullRequestsWorkInGitHubAlerts() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo("me/alerts", "main", Map.of());
        new GitHubIssueNotifier(gh, "me/alerts", List.of())
                .send(
                        Channel.GITHUB,
                        new Message(
                                "k",
                                Severity.HIGH,
                                "Fix failed",
                                "Ticket: https://github.com/me/app/issues/7\n"
                                        + "See https://github.com/me/app/pull/8.\n"
                                        + "Not https://github.com/evil/x/issues/1/../../y"
                                        + " or https://evil.example/me/app/issues/7"));
        String body = gh.issueBody(gh.issues().get(0));
        assertTrue(body.contains("Ticket: https://github.com/me/app/issues/7\n"), body);
        assertTrue(body.contains("See https://github.com/me/app/pull/8."), body);
        assertFalse(body.contains("https://github.com/evil"), body);
        assertFalse(body.contains("https://evil"), body);
    }
}
