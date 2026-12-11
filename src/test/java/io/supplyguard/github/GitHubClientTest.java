package io.supplyguard.github;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * T7.8, FR-13, FR-15, NFR-3. Partitions. client: mock, HTTP with recorded responses; write target:
 * agent branch, default branch, other branch; read: found, missing; marker: present, absent;
 * status: 2xx, 404, 403 limit, 500.
 */
@Tag("blackbox")
class GitHubClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC);

    /** Replays queued responses and remembers requests. */
    static final class Replay implements HttpTransport {
        final Deque<Response> responses = new ArrayDeque<>();
        final List<Request> sent = new ArrayList<>();

        Replay then(int status, String body) {
            responses.add(new Response(status, Map.of(), body));
            return this;
        }

        @Override
        public Response send(Request request) {
            sent.add(request);
            return responses.removeFirst();
        }
    }

    @Test
    void t78_mockRefusesWritesOutsideAgentBranches() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo("me/demo", "main", Map.of("a.txt", "1"));
        assertThrows(
                IllegalArgumentException.class,
                () -> gh.writeFile("me/demo", "main", "a.txt", "2", "m"));
        assertThrows(IllegalArgumentException.class, () -> gh.createBranch("me/demo", "main", "x"));
        assertThrows(IllegalArgumentException.class, () -> gh.deleteBranch("me/demo", "main"));
        assertThrows(
                IllegalArgumentException.class,
                () -> gh.writeFile("me/demo", "feature/x", "a.txt", "2", "m"));
        assertEquals("1", gh.readFile("me/demo", "main", "a.txt").orElseThrow());
    }

    @Test
    void t78_httpClientRefusesWritesOutsideAgentBranchesBeforeSending() {
        Replay t = new Replay();
        HttpGitHubClient gh = new HttpGitHubClient(t, "tok", CLOCK);
        assertThrows(
                IllegalArgumentException.class,
                () -> gh.writeFile("me/demo", "main", "a.txt", "2", "m"));
        assertThrows(
                IllegalArgumentException.class, () -> gh.createBranch("me/demo", "main", "abc"));
        assertThrows(IllegalArgumentException.class, () -> gh.deleteBranch("me/demo", "main"));
        assertTrue(t.sent.isEmpty());
    }

    @Test
    void mock_branchesFilesPullRequestsAndIssues() {
        MockGitHub gh = new MockGitHub();
        gh.addRepo("me/demo", "main", Map.of("requirements.txt", "pyyaml==5.3\n"));
        String head = gh.branchHead("me/demo", "main").orElseThrow();
        gh.createBranch("me/demo", "supplyguard/fix", head);
        gh.writeFile("me/demo", "supplyguard/fix", "requirements.txt", "pyyaml==5.4\n", "bump");
        assertEquals(
                "pyyaml==5.3\n", gh.readFile("me/demo", "main", "requirements.txt").orElseThrow());
        assertEquals(
                "pyyaml==5.4\n",
                gh.readFile("me/demo", "supplyguard/fix", "requirements.txt").orElseThrow());
        assertEquals(List.of("requirements.txt"), gh.listFiles("me/demo", "supplyguard/fix"));
        String url =
                gh.openPullRequest(
                        new NewPullRequest(
                                "me/demo", "supplyguard/fix", "main", "t", "body <!-- m1 -->"));
        assertEquals(Optional.of(url), gh.findByMarker("me/demo", "<!-- m1 -->"));
        assertEquals(Optional.empty(), gh.findByMarker("me/demo", "<!-- m2 -->"));
        String issue = gh.openIssue("me/demo", "t", "b <!-- m2 -->");
        gh.comment(issue, "again");
        assertEquals(List.of("again"), gh.comments(issue));
        gh.deleteBranch("me/demo", "supplyguard/fix");
        assertFalse(gh.branches("me/demo").contains("supplyguard/fix"));
        assertEquals(1, gh.pullRequests().size());
    }

    @Test
    void http_readsFilesAndBranches() throws Exception {
        String content =
                Base64.getEncoder()
                        .encodeToString("pyyaml==5.3\n".getBytes(StandardCharsets.UTF_8));
        Replay t =
                new Replay()
                        .then(
                                200,
                                "{\"content\":\""
                                        + content
                                        + "\",\"encoding\":\"base64\",\"sha\":\"s1\"}")
                        .then(404, "{}")
                        .then(200, "{\"object\":{\"sha\":\"abc123\"}}")
                        .then(200, "{\"default_branch\":\"trunk\"}")
                        .then(
                                200,
                                "{\"tree\":[{\"path\":\"a.py\",\"type\":\"blob\"},{\"path\":\"src\",\"type\":\"tree\"}],\"truncated\":false}");
        HttpGitHubClient gh = new HttpGitHubClient(t, "tok", CLOCK);
        assertEquals(
                Optional.of("pyyaml==5.3\n"), gh.readFile("me/demo", "main", "requirements.txt"));
        assertEquals(Optional.empty(), gh.readFile("me/demo", "main", "nope.txt"));
        assertEquals(Optional.of("abc123"), gh.branchHead("me/demo", "main"));
        assertEquals("trunk", gh.defaultBranch("me/demo"));
        assertEquals(List.of("a.py"), gh.listFiles("me/demo", "main"));
        HttpTransport.Request first = t.sent.get(0);
        assertEquals(
                "https://api.github.com/repos/me/demo/contents/requirements.txt?ref=main",
                first.uri().toString());
        assertEquals("Bearer tok", first.headers().get("Authorization"));
        assertFalse(first.toString().contains("tok"));
    }

    @Test
    void http_writesOnAgentBranchAndOpensPullRequest() throws Exception {
        Replay t =
                new Replay()
                        .then(200, "{\"sha\":\"old\",\"content\":\"\",\"encoding\":\"base64\"}")
                        .then(200, "{}")
                        .then(201, "{\"html_url\":\"https://github.com/me/demo/pull/7\"}")
                        .then(201, "{}");
        HttpGitHubClient gh = new HttpGitHubClient(t, "tok", CLOCK);
        gh.writeFile("me/demo", "supplyguard/fix", "requirements.txt", "pyyaml==5.4\n", "bump");
        String url =
                gh.openPullRequest(
                        new NewPullRequest("me/demo", "supplyguard/fix", "main", "t", "b"));
        gh.comment(url, "hello");
        assertEquals("https://github.com/me/demo/pull/7", url);
        HttpTransport.Request put = t.sent.get(1);
        assertEquals("PUT", put.method());
        JsonNode body = JSON.readTree(put.body().orElseThrow());
        assertEquals("supplyguard/fix", body.get("branch").asText());
        assertEquals("old", body.get("sha").asText());
        assertEquals(
                "pyyaml==5.4\n",
                new String(
                        Base64.getDecoder().decode(body.get("content").asText()),
                        StandardCharsets.UTF_8));
        assertEquals("https://api.github.com/repos/me/demo/pulls", t.sent.get(2).uri().toString());
        assertEquals(
                "https://api.github.com/repos/me/demo/issues/7/comments",
                t.sent.get(3).uri().toString());
    }

    @Test
    void http_findsMarkerInOpenIssuesAndPullRequests() {
        Replay t =
                new Replay()
                        .then(
                                200,
                                "[{\"html_url\":\"https://github.com/me/demo/issues/1\",\"body\":\"x\"},"
                                        + "{\"html_url\":\"https://github.com/me/demo/pull/2\",\"body\":\"y <!-- m -->\"}]");
        HttpGitHubClient gh = new HttpGitHubClient(t, "tok", CLOCK);
        assertEquals(
                Optional.of("https://github.com/me/demo/pull/2"),
                gh.findByMarker("me/demo", "<!-- m -->"));
        assertTrue(t.sent.get(0).uri().getQuery().contains("state=open"));
    }

    @Test
    void http_errorsAreReported() {
        Replay limited = new Replay();
        limited.responses.add(
                new HttpTransport.Response(
                        403, Map.of("x-ratelimit-remaining", List.of("0")), "{}"));
        assertThrows(
                RateLimitedException.class,
                () -> new HttpGitHubClient(limited, "t", CLOCK).defaultBranch("me/demo"));
        Replay broken = new Replay().then(500, "{}");
        assertThrows(
                ServiceException.class,
                () -> new HttpGitHubClient(broken, "t", CLOCK).defaultBranch("me/demo"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new HttpGitHubClient(broken, "t", CLOCK)
                                .comment("https://evil.example/x/y/issues/1", "b"));
    }
}
