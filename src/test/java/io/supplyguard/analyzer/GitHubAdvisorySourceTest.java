package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Advisory;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Ecosystem;
import io.supplyguard.core.HttpTransport;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-6, NFR-8. The response bodies are hand-written to the documented field names of GitHub's
 * global advisories API; they are not recordings. Partitions. page: one, two linked, next link to
 * another host; vulnerability: pip, npm, other ecosystem, unreadable range; score: v3, v4 only,
 * none; status: 200, 429, 403 with limit spent, 403 other, 500; token: present, absent.
 */
@Tag("blackbox")
class GitHubAdvisorySourceTest {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-11T00:00:00Z"), ZoneOffset.UTC);

    static final String PAGE_1 =
            """
            [
              {
                "ghsa_id": "GHSA-35jh-r3h4-6jhm",
                "cve_id": "CVE-2021-23337",
                "identifiers": [
                  {"type": "GHSA", "value": "GHSA-35jh-r3h4-6jhm"},
                  {"type": "CVE", "value": "CVE-2021-23337"}
                ],
                "summary": "Command injection in lodash <img src=x>",
                "severity": "high",
                "updated_at": "2026-12-10T08:00:00Z",
                "cvss_severities": {
                  "cvss_v3": {"vector_string": "CVSS:3.1/AV:N", "score": 7.2},
                  "cvss_v4": {"vector_string": null, "score": 0.0}
                },
                "vulnerabilities": [
                  {
                    "package": {"ecosystem": "npm", "name": "lodash"},
                    "vulnerable_version_range": "< 4.17.21",
                    "first_patched_version": "4.17.21",
                    "vulnerable_functions": ["template"]
                  },
                  {
                    "package": {"ecosystem": "maven", "name": "org.example:x"},
                    "vulnerable_version_range": "< 1.0",
                    "first_patched_version": "1.0",
                    "vulnerable_functions": []
                  }
                ]
              },
              {
                "ghsa_id": "GHSA-8q59-q68h-6hv4",
                "cve_id": null,
                "identifiers": [{"type": "GHSA", "value": "GHSA-8q59-q68h-6hv4"}],
                "summary": "Arbitrary code execution in PyYAML",
                "severity": "critical",
                "updated_at": "2026-12-09T08:00:00Z",
                "cvss_severities": {
                  "cvss_v3": {"vector_string": null, "score": null},
                  "cvss_v4": {"vector_string": "CVSS:4.0/AV:N", "score": 9.3}
                },
                "vulnerabilities": [
                  {
                    "package": {"ecosystem": "pip", "name": "PyYAML"},
                    "vulnerable_version_range": ">= 5.1, < 5.4",
                    "first_patched_version": {"identifier": "5.4"},
                    "vulnerable_functions": ["load", "full_load"]
                  },
                  {
                    "package": {"ecosystem": "pip", "name": "pyyaml-ext"},
                    "vulnerable_version_range": "this is not a range",
                    "first_patched_version": null,
                    "vulnerable_functions": null
                  }
                ]
              }
            ]
            """;

    static final String PAGE_2 =
            """
            [
              {
                "ghsa_id": "GHSA-old0-old0-old0",
                "cve_id": "CVE-2020-0001",
                "identifiers": [],
                "summary": "Old",
                "severity": "low",
                "updated_at": "2026-11-01T00:00:00Z",
                "cvss_severities": null,
                "vulnerabilities": [
                  {"package": {"ecosystem": "npm", "name": "minimist"}, "vulnerable_version_range": "< 1.2.6",
                   "first_patched_version": "1.2.6", "vulnerable_functions": []}
                ]
              }
            ]
            """;

    /** A transport that replays queued responses and remembers requests. */
    static final class Replay implements HttpTransport {
        final Deque<Response> responses = new ArrayDeque<>();
        final List<Request> sent = new ArrayList<>();

        Replay then(int status, Map<String, List<String>> headers, String body) {
            responses.add(new Response(status, headers, body));
            return this;
        }

        @Override
        public Response send(Request request) {
            sent.add(request);
            return responses.removeFirst();
        }
    }

    private static Map<String, List<String>> next(String url) {
        return Map.of(
                "Link",
                List.of(
                        "<"
                                + url
                                + ">; rel=\"next\", <https://api.github.com/advisories?last>; rel=\"last\""));
    }

    @Test
    void fr6_advisoriesAreMappedPerPackage() {
        Replay t = new Replay().then(200, Map.of(), PAGE_1);
        List<Advisory> all =
                new GitHubAdvisorySource(t, Optional.of("tok"), CLOCK)
                        .fetchChanges(Instant.parse("2026-12-01T00:00:00Z"));
        assertEquals(2, all.size());
        Advisory lodash =
                all.stream()
                        .filter(a -> a.packageName().equals("lodash"))
                        .findFirst()
                        .orElseThrow();
        assertEquals("GHSA-35jh-r3h4-6jhm", lodash.id());
        assertEquals(Set.of("CVE-2021-23337"), lodash.aliases());
        assertEquals(Ecosystem.NPM, lodash.ecosystem());
        assertEquals(List.of("< 4.17.21"), lodash.affectedRanges());
        assertEquals(List.of("4.17.21"), lodash.fixedVersions());
        assertEquals(Set.of("template"), lodash.vulnerableFunctions());
        assertEquals(7.2, lodash.cvss().getAsDouble());
        assertEquals(Optional.of(Severity.HIGH), lodash.label());
        Advisory yaml =
                all.stream()
                        .filter(a -> a.packageName().equals("PyYAML"))
                        .findFirst()
                        .orElseThrow();
        assertEquals(Ecosystem.PYPI, yaml.ecosystem());
        assertEquals(9.3, yaml.cvss().getAsDouble());
        assertEquals(List.of("5.4"), yaml.fixedVersions());
        assertEquals(Optional.of(Severity.CRITICAL), yaml.label());

        HttpTransport.Request r = t.sent.get(0);
        assertEquals("Bearer tok", r.headers().get("Authorization"));
        assertEquals("application/vnd.github+json", r.headers().get("Accept"));
        assertTrue(r.uri().getQuery().contains("sort=updated"));
        assertTrue(r.uri().getQuery().contains("direction=desc"));
    }

    @Test
    void fr6_pagingFollowsNextLinkAndStopsAtTheWatermark() {
        Replay t =
                new Replay()
                        .then(
                                200,
                                next("https://api.github.com/advisories?after=abc&per_page=100"),
                                PAGE_1)
                        .then(200, next("https://api.github.com/advisories?after=def"), PAGE_2);
        List<Advisory> all =
                new GitHubAdvisorySource(t, Optional.empty(), CLOCK)
                        .fetchChanges(Instant.parse("2026-12-01T00:00:00Z"));
        assertEquals(2, t.sent.size());
        assertEquals(
                "https://api.github.com/advisories?after=abc&per_page=100",
                t.sent.get(1).uri().toString());
        assertFalse(t.sent.get(0).headers().containsKey("Authorization"));
        assertTrue(all.stream().noneMatch(a -> a.packageName().equals("minimist")));
    }

    @Test
    void fr6_nextLinkToAnotherHostIsNotFollowed() {
        Replay t = new Replay().then(200, next("https://evil.example/steal"), PAGE_1);
        new GitHubAdvisorySource(t, Optional.of("tok"), CLOCK).fetchChanges(Instant.EPOCH);
        assertEquals(1, t.sent.size());
    }

    @Test
    void fr6_rateLimitsAndErrorsAreReported() {
        Replay t = new Replay().then(429, Map.of("Retry-After", List.of("30")), "{}");
        RateLimitedException e =
                assertThrows(
                        RateLimitedException.class,
                        () ->
                                new GitHubAdvisorySource(t, Optional.empty(), CLOCK)
                                        .fetchChanges(Instant.EPOCH));
        assertEquals(Duration.ofSeconds(30), e.waitTime());

        long reset = CLOCK.instant().plusSeconds(120).getEpochSecond();
        Replay spent =
                new Replay()
                        .then(
                                403,
                                Map.of(
                                        "x-ratelimit-remaining",
                                        List.of("0"),
                                        "x-ratelimit-reset",
                                        List.of(Long.toString(reset))),
                                "{}");
        RateLimitedException e2 =
                assertThrows(
                        RateLimitedException.class,
                        () ->
                                new GitHubAdvisorySource(spent, Optional.empty(), CLOCK)
                                        .fetchChanges(Instant.EPOCH));
        assertEquals(Duration.ofSeconds(120), e2.waitTime());

        Replay forbidden =
                new Replay().then(403, Map.of("x-ratelimit-remaining", List.of("10")), "{}");
        ServiceException e3 =
                assertThrows(
                        ServiceException.class,
                        () ->
                                new GitHubAdvisorySource(forbidden, Optional.empty(), CLOCK)
                                        .fetchChanges(Instant.EPOCH));
        assertFalse(e3 instanceof RateLimitedException);

        Replay broken = new Replay().then(200, Map.of(), "{not json");
        assertThrows(
                ServiceException.class,
                () ->
                        new GitHubAdvisorySource(broken, Optional.empty(), CLOCK)
                                .fetchChanges(Instant.EPOCH));
    }

    @Test
    void fr6_queryAsksPerEcosystemByPackageName() {
        Replay t = new Replay().then(200, Map.of(), PAGE_1).then(200, Map.of(), "[]");
        List<Advisory> found =
                new GitHubAdvisorySource(t, Optional.empty(), CLOCK)
                        .query(
                                List.of(
                                        new Dependency(
                                                Ecosystem.NPM,
                                                "lodash",
                                                "4.17.20",
                                                true,
                                                Optional.empty()),
                                        new Dependency(
                                                Ecosystem.PYPI,
                                                "requests",
                                                "2.0.0",
                                                true,
                                                Optional.empty())));
        assertEquals(2, t.sent.size());
        String q0 = t.sent.get(0).uri().getQuery();
        String q1 = t.sent.get(1).uri().getQuery();
        assertTrue(q0.contains("ecosystem=npm") && q0.contains("affects=lodash"), q0);
        assertTrue(q1.contains("ecosystem=pip") && q1.contains("affects=requests"), q1);
        assertTrue(
                found.stream()
                        .allMatch(a -> Set.of("lodash", "requests").contains(a.packageName())));
    }
}
