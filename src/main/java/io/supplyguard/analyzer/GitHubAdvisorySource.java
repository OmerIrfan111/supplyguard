package io.supplyguard.analyzer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.supplyguard.adt.VersionRange;
import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads reviewed advisories from GitHub's global advisory database ({@code GET /advisories}), one
 * {@link Advisory} per affected pip or npm package (FR-6).
 *
 * <p>Paging follows the {@code rel="next"} link only when it points back to {@code
 * https://api.github.com}, so a forged header cannot send the token elsewhere. Changes are read
 * newest first and reading stops at the first advisory older than the watermark. Entries whose
 * version range cannot be read are skipped and counted in the log. Immutable and safe for many
 * threads if the transport is.
 */
public final class GitHubAdvisorySource implements AdvisorySource {
    private static final Logger LOG = LoggerFactory.getLogger(GitHubAdvisorySource.class);
    private static final String HOST = "api.github.com";
    private static final String BASE = "https://" + HOST + "/advisories";
    private static final String API_VERSION = "2026-03-10";
    private static final int MAX_PAGES = 50;
    private static final int NAMES_PER_QUERY = 100;
    private static final Pattern NEXT = Pattern.compile("<([^>]{1,2000})>\\s*;\\s*rel=\"next\"");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpTransport transport;
    private final Optional<String> token;
    private final Clock clock;

    /**
     * Creates the source.
     *
     * @param transport sends requests
     * @param token GitHub token; without one the public rate limit applies
     * @param clock current time, for rate limit waits
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is sent until a method is called
     */
    public GitHubAdvisorySource(HttpTransport transport, Optional<String> token, Clock clock) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.token = Objects.requireNonNull(token, "token");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Fetches advisories updated at or after a moment, newest first.
     *
     * @param since the watermark
     * @return pip and npm advisories updated at or after since
     * @throws RateLimitedException if GitHub limits the rate
     * @throws ServiceException on any other failure
     * @requires since is not null
     * @ensures every result was updated at or after since
     */
    @Override
    public List<Advisory> fetchChanges(Instant since) {
        Objects.requireNonNull(since, "since");
        List<Advisory> out = new ArrayList<>();
        URI uri = URI.create(BASE + "?type=reviewed&sort=updated&direction=desc&per_page=100");
        for (int page = 0; page < MAX_PAGES && uri != null; page++) {
            HttpTransport.Response response = get(uri);
            boolean older = false;
            for (JsonNode node : array(response.body())) {
                Instant updated = instant(node.path("updated_at"));
                if (updated.isBefore(since)) {
                    older = true;
                    break;
                }
                out.addAll(map(node, updated));
            }
            uri = older ? null : next(response).orElse(null);
        }
        return List.copyOf(out);
    }

    /**
     * Finds advisories for the packages' names, asking once per ecosystem and batch of names.
     *
     * @param dependencies packages in use
     * @return advisories naming those packages, whatever their version
     * @throws RateLimitedException if GitHub limits the rate
     * @throws ServiceException on any other failure
     * @requires dependencies and its elements are not null
     * @ensures dependencies is not modified
     */
    @Override
    public List<Advisory> query(Collection<Dependency> dependencies) {
        Map<Ecosystem, Set<String>> names = new HashMap<>();
        for (Dependency d : dependencies) {
            names.computeIfAbsent(d.ecosystem(), e -> new TreeSet<>()).add(d.name());
        }
        List<Advisory> out = new ArrayList<>();
        for (Ecosystem eco : List.of(Ecosystem.NPM, Ecosystem.PYPI)) {
            List<String> all = new ArrayList<>(names.getOrDefault(eco, Set.of()));
            for (int i = 0; i < all.size(); i += NAMES_PER_QUERY) {
                String affects =
                        String.join(",", all.subList(i, Math.min(all.size(), i + NAMES_PER_QUERY)));
                URI uri =
                        URI.create(
                                BASE
                                        + "?type=reviewed&per_page=100&ecosystem="
                                        + (eco == Ecosystem.NPM ? "npm" : "pip")
                                        + "&affects="
                                        + URLEncoder.encode(affects, StandardCharsets.UTF_8));
                Set<String> wanted =
                        new TreeSet<>(all.subList(i, Math.min(all.size(), i + NAMES_PER_QUERY)));
                for (int page = 0; page < MAX_PAGES && uri != null; page++) {
                    HttpTransport.Response response = get(uri);
                    for (JsonNode node : array(response.body())) {
                        for (Advisory a : map(node, instant(node.path("updated_at")))) {
                            if (a.ecosystem() == eco && wanted.contains(a.packageName())) {
                                out.add(a);
                            }
                        }
                    }
                    uri = next(response).orElse(null);
                }
            }
        }
        return List.copyOf(out);
    }

    private HttpTransport.Response get(URI uri) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", "application/vnd.github+json");
        headers.put("X-GitHub-Api-Version", API_VERSION);
        token.ifPresent(t -> headers.put("Authorization", "Bearer " + t));
        HttpTransport.Response r =
                transport.send(new HttpTransport.Request("GET", uri, headers, Optional.empty()));
        boolean spent =
                r.header("x-ratelimit-remaining").map(v -> v.strip().equals("0")).orElse(false);
        if (r.status() == 429
                || (r.status() == 403 && (spent || r.header("retry-after").isPresent()))) {
            throw RateLimitedException.from("GitHub rate limit reached", r, clock.instant());
        }
        if (!r.ok()) {
            throw new ServiceException("GitHub advisories returned status " + r.status(), null);
        }
        return r;
    }

    private static JsonNode array(String body) {
        try {
            JsonNode root = JSON.readTree(body);
            if (root == null || !root.isArray()) {
                throw new ServiceException("GitHub advisories did not return a list", null);
            }
            return root;
        } catch (JsonProcessingException e) {
            throw new ServiceException("GitHub advisories returned invalid JSON", e);
        }
    }

    private static Optional<URI> next(HttpTransport.Response r) {
        Optional<String> link = r.header("link");
        if (link.isEmpty()) {
            return Optional.empty();
        }
        Matcher m = NEXT.matcher(link.get());
        if (!m.find()) {
            return Optional.empty();
        }
        try {
            URI uri = URI.create(m.group(1));
            if ("https".equals(uri.getScheme())
                    && HOST.equals(uri.getHost())
                    && uri.getPort() == -1) {
                return Optional.of(uri);
            }
            LOG.warn("Ignoring a next link that leaves {}", HOST);
        } catch (IllegalArgumentException e) {
            LOG.warn("Ignoring an unreadable next link");
        }
        return Optional.empty();
    }

    private static Instant instant(JsonNode node) {
        try {
            return Instant.parse(node.asText());
        } catch (DateTimeParseException e) {
            throw new ServiceException("An advisory has no valid updated_at", e);
        }
    }

    private static List<Advisory> map(JsonNode node, Instant updated) {
        String id = node.path("ghsa_id").asText("");
        if (id.isBlank()) {
            return List.of();
        }
        Set<String> aliases = new LinkedHashSet<>();
        if (node.path("cve_id").isTextual()) {
            aliases.add(node.get("cve_id").asText());
        }
        for (JsonNode ident : node.path("identifiers")) {
            String v = ident.path("value").asText("");
            if (!v.isBlank()) {
                aliases.add(v);
            }
        }
        aliases.remove(id);
        OptionalDouble cvss = score(node.path("cvss_severities"));
        Optional<Severity> label = label(node.path("severity").asText(""));
        String summary = node.path("summary").asText("");
        List<Advisory> out = new ArrayList<>();
        int skipped = 0;
        for (JsonNode v : node.path("vulnerabilities")) {
            Optional<Ecosystem> eco = ecosystem(v.path("package").path("ecosystem").asText(""));
            String name = v.path("package").path("name").asText("");
            String range = v.path("vulnerable_version_range").asText("");
            if (eco.isEmpty() || name.isBlank()) {
                continue;
            }
            try {
                VersionRange.parse(eco.get(), range);
            } catch (IllegalArgumentException e) {
                skipped++;
                continue;
            }
            List<String> fixed = new ArrayList<>();
            JsonNode patched = v.path("first_patched_version");
            String fix =
                    patched.isTextual() ? patched.asText() : patched.path("identifier").asText("");
            if (!fix.isBlank()) {
                fixed.add(fix);
            }
            Set<String> functions = new LinkedHashSet<>();
            for (JsonNode f : v.path("vulnerable_functions")) {
                if (f.isTextual() && !f.asText().isBlank()) {
                    functions.add(f.asText());
                }
            }
            out.add(
                    new Advisory(
                            id,
                            aliases,
                            eco.get(),
                            name,
                            List.of(range),
                            fixed,
                            functions,
                            cvss,
                            label,
                            summary,
                            updated));
        }
        if (skipped > 0) {
            LOG.warn(
                    "Skipped {} package entries of {} with unreadable version ranges", skipped, id);
        }
        return out;
    }

    private static OptionalDouble score(JsonNode severities) {
        for (String key : List.of("cvss_v3", "cvss_v4")) {
            JsonNode s = severities.path(key);
            if (s.path("score").isNumber() && s.path("vector_string").isTextual()) {
                double v = s.get("score").asDouble();
                if (v >= 0 && v <= 10) {
                    return OptionalDouble.of(v);
                }
            }
        }
        return OptionalDouble.empty();
    }

    private static Optional<Severity> label(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "low" -> Optional.of(Severity.LOW);
            case "medium", "moderate" -> Optional.of(Severity.MEDIUM);
            case "high" -> Optional.of(Severity.HIGH);
            case "critical" -> Optional.of(Severity.CRITICAL);
            default -> Optional.empty();
        };
    }

    private static Optional<Ecosystem> ecosystem(String s) {
        return switch (s) {
            case "npm" -> Optional.of(Ecosystem.NPM);
            case "pip" -> Optional.of(Ecosystem.PYPI);
            default -> Optional.empty();
        };
    }
}
