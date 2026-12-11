package io.supplyguard.github;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.core.Checks;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Talks to the GitHub REST API (FR-13, FR-15, FR-16). Every write is checked against the agent
 * branch prefix before anything is sent, so a bug elsewhere cannot push to the default branch; the
 * repository's branch protection is the second line of defence. There is no merge operation.
 * Immutable and safe for many threads if the transport is.
 */
public final class HttpGitHubClient implements GitHubClient {
    private static final String API = "https://api.github.com";
    private static final String API_VERSION = "2026-03-10";
    private static final int MARKER_PAGES = 3;
    private static final Pattern ISSUE_URL =
            Pattern.compile(
                    "https://github\\.com/([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)/(?:issues|pull)/(\\d{1,9})");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpTransport transport;
    private final String token;
    private final Clock clock;

    /**
     * Creates the client.
     *
     * @param transport sends requests
     * @param token GitHub token with contents, pull requests and issues permission; never logged
     * @param clock current time, for rate limit waits
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if token is blank
     * @requires true
     * @ensures nothing is sent until a method is called
     */
    public HttpGitHubClient(HttpTransport transport, String token, Clock clock) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.token = Checks.text(token, "token");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public Optional<String> readFile(String repo, String ref, String path) {
        Optional<JsonNode> node =
                getOptional(repoPath(repo) + "/contents/" + segments(path) + "?ref=" + enc(ref));
        if (node.isEmpty()) {
            return Optional.empty();
        }
        JsonNode n = node.get();
        if (!"base64".equals(n.path("encoding").asText()) || !n.path("content").isTextual()) {
            throw new ServiceException("GitHub did not return file content for " + path, null);
        }
        byte[] bytes = Base64.getMimeDecoder().decode(n.get("content").asText());
        return Optional.of(new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public Optional<String> branchHead(String repo, String branch) {
        return getOptional(repoPath(repo) + "/git/ref/heads/" + segments(branch))
                .map(n -> n.path("object").path("sha").asText(""))
                .filter(s -> !s.isBlank());
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public String defaultBranch(String repo) {
        String d = send("GET", repoPath(repo), null).path("default_branch").asText("");
        if (d.isBlank()) {
            throw new ServiceException("GitHub did not name a default branch for " + repo, null);
        }
        return d;
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public List<String> listFiles(String repo, String ref) {
        JsonNode tree =
                send("GET", repoPath(repo) + "/git/trees/" + enc(ref) + "?recursive=1", null);
        List<String> out = new ArrayList<>();
        for (JsonNode e : tree.path("tree")) {
            if ("blob".equals(e.path("type").asText())) {
                out.add(e.path("path").asText());
            }
        }
        return List.copyOf(out);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public void writeFile(String repo, String branch, String path, String content, String message) {
        MockGitHub.requireAgentBranch(branch);
        Checks.text(message, "message");
        String url = repoPath(repo) + "/contents/" + segments(path);
        Optional<String> sha =
                getOptional(url + "?ref=" + enc(branch))
                        .map(n -> n.path("sha").asText(""))
                        .filter(s -> !s.isBlank());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        body.put(
                "content",
                Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        body.put("branch", branch);
        sha.ifPresent(s -> body.put("sha", s));
        send("PUT", url, body);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public void createBranch(String repo, String branch, String fromCommit) {
        MockGitHub.requireAgentBranch(branch);
        send(
                "POST",
                repoPath(repo) + "/git/refs",
                Map.of("ref", "refs/heads/" + branch, "sha", fromCommit));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public void deleteBranch(String repo, String branch) {
        MockGitHub.requireAgentBranch(branch);
        HttpTransport.Response r =
                raw("DELETE", repoPath(repo) + "/git/refs/heads/" + segments(branch), null);
        if (r.status() != 404 && r.status() != 422) {
            check(r);
        }
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public Optional<String> findByMarker(String repo, String marker) {
        for (int page = 1; page <= MARKER_PAGES; page++) {
            JsonNode items =
                    send(
                            "GET",
                            repoPath(repo) + "/issues?state=open&per_page=100&page=" + page,
                            null);
            for (JsonNode i : items) {
                if (i.path("body").asText("").contains(marker)) {
                    return Optional.of(i.path("html_url").asText());
                }
            }
            if (items.size() < 100) {
                break;
            }
        }
        return Optional.empty();
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public String openPullRequest(NewPullRequest request) {
        JsonNode n =
                send(
                        "POST",
                        repoPath(request.repo()) + "/pulls",
                        Map.of(
                                "title",
                                request.title(),
                                "head",
                                request.head(),
                                "base",
                                request.base(),
                                "body",
                                request.body()));
        return url(n);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public String openIssue(String repo, String title, String body) {
        return url(send("POST", repoPath(repo) + "/issues", Map.of("title", title, "body", body)));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public void comment(String url, String body) {
        Matcher m = ISSUE_URL.matcher(url);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not a GitHub issue or pull request address");
        }
        send(
                "POST",
                API + "/repos/" + m.group(1) + "/issues/" + m.group(2) + "/comments",
                Map.of("body", body));
    }

    private static String url(JsonNode n) {
        String u = n.path("html_url").asText("");
        if (!u.startsWith("https://github.com/")) {
            throw new ServiceException("GitHub returned no address", null);
        }
        return u;
    }

    private static String repoPath(String repo) {
        Checks.repository(repo);
        return API + "/repos/" + repo;
    }

    private static String segments(String path) {
        List<String> parts = new ArrayList<>();
        for (String s : path.split("/", -1)) {
            if (s.isEmpty() || s.equals(".") || s.equals("..")) {
                throw new IllegalArgumentException("Invalid path: " + path);
            }
            parts.add(enc(s));
        }
        return String.join("/", parts);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private Optional<JsonNode> getOptional(String url) {
        HttpTransport.Response r = raw("GET", url, null);
        if (r.status() == 404) {
            return Optional.empty();
        }
        return Optional.of(parse(check(r)));
    }

    private JsonNode send(String method, String url, Object body) {
        return parse(check(raw(method, url, body)));
    }

    private HttpTransport.Response raw(String method, String url, Object body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/vnd.github+json");
        headers.put("X-GitHub-Api-Version", API_VERSION);
        headers.put("Authorization", "Bearer " + token);
        Optional<String> payload = Optional.empty();
        if (body != null) {
            headers.put("Content-Type", "application/json");
            try {
                payload = Optional.of(JSON.writeValueAsString(body));
            } catch (JsonProcessingException e) {
                throw new ServiceException("Cannot encode a GitHub request", e);
            }
        }
        return transport.send(new HttpTransport.Request(method, URI.create(url), headers, payload));
    }

    private HttpTransport.Response check(HttpTransport.Response r) {
        boolean spent =
                r.header("x-ratelimit-remaining").map(v -> v.strip().equals("0")).orElse(false);
        if (r.status() == 429
                || (r.status() == 403 && (spent || r.header("retry-after").isPresent()))) {
            throw RateLimitedException.from("GitHub rate limit reached", r, clock.instant());
        }
        if (!r.ok()) {
            throw new ServiceException("GitHub returned status " + r.status(), null);
        }
        return r;
    }

    private static JsonNode parse(HttpTransport.Response r) {
        if (r.body().isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return JSON.readTree(r.body());
        } catch (JsonProcessingException e) {
            throw new ServiceException("GitHub returned invalid JSON", e);
        }
    }
}
