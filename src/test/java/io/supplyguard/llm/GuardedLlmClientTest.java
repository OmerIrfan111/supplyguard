package io.supplyguard.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.RateLimitedException;
import io.supplyguard.core.Reachability;
import io.supplyguard.core.ServiceException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * T6.4, FR-9, NFR-3, NFR-8. Partitions. primary: answers, malformed, rate limited, fails, hangs;
 * fallback: none, answers, fails; budget: left, spent, renewed next day; cache: miss, hit;
 * evidence: verified, wrong file, wrong line, line without the function.
 */
@Tag("blackbox")
class GuardedLlmClientTest {
    private static final AssessmentRequest REQUEST =
            new AssessmentRequest(
                    "F-1",
                    "pyyaml",
                    "unsafe load",
                    Set.of("load"),
                    Map.of("app/main.py", "import yaml\n\ncfg = yaml.load(s)\n"));

    private static final Assessment GOOD =
            new Assessment(
                    Reachability.REACHABLE,
                    Optional.of(new Evidence("app/main.py", 3)),
                    Set.of(ActionType.OPEN_FIX_PR),
                    "line 3 calls yaml.load");

    /** A clock whose time tests move by hand. */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-11T10:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static GuardedLlmClient guarded(
            LlmClient primary, LlmClient fallback, int budget, Clock clock) {
        return new GuardedLlmClient(
                primary, Optional.ofNullable(fallback), budget, Duration.ofMillis(300), clock);
    }

    @Test
    void t64_goodAnswerIsReturnedAndCached() {
        AtomicInteger calls = new AtomicInteger();
        GuardedLlmClient c =
                guarded(
                        r -> {
                            calls.incrementAndGet();
                            return GOOD;
                        },
                        null,
                        10,
                        new MutableClock());
        assertEquals(GOOD, c.assess(REQUEST));
        assertEquals(GOOD, c.assess(REQUEST));
        assertEquals(1, calls.get());
        assertEquals(1, c.callsToday());
    }

    @Test
    void t64_malformedOutputBecomesUnknown() {
        GuardedLlmClient c =
                guarded(
                        r -> {
                            throw new LlmFormatException("bad JSON");
                        },
                        null,
                        10,
                        new MutableClock());
        Assessment a = c.assess(REQUEST);
        assertEquals(Reachability.UNKNOWN, a.reachability());
        assertEquals(Set.of(), a.proposedActions());
    }

    @Test
    void t64_timeoutBecomesUnknown() {
        GuardedLlmClient c =
                guarded(
                        r -> {
                            try {
                                Thread.sleep(5_000);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return GOOD;
                        },
                        null,
                        10,
                        new MutableClock());
        long start = System.nanoTime();
        Assessment a = c.assess(REQUEST);
        assertEquals(Reachability.UNKNOWN, a.reachability());
        assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3_000);
        assertTrue(a.explanation().contains("time"));
    }

    @Test
    void t64_rateLimitFallsBackThenUnknown() {
        LlmClient limited =
                r -> {
                    throw new RateLimitedException("429", Duration.ofSeconds(30));
                };
        assertEquals(GOOD, guarded(limited, r -> GOOD, 10, new MutableClock()).assess(REQUEST));
        LlmClient broken =
                r -> {
                    throw new ServiceException("down", null);
                };
        assertEquals(
                Reachability.UNKNOWN,
                guarded(limited, broken, 10, new MutableClock()).assess(REQUEST).reachability());
    }

    @Test
    void t64_unexpectedExceptionNeverEscapes() {
        GuardedLlmClient c =
                guarded(
                        r -> {
                            throw new IllegalStateException("bug");
                        },
                        null,
                        10,
                        new MutableClock());
        assertEquals(Reachability.UNKNOWN, c.assess(REQUEST).reachability());
    }

    @Test
    void t64_spentBudgetGivesUnknownUntilTheNextDay() {
        MutableClock clock = new MutableClock();
        AtomicInteger calls = new AtomicInteger();
        GuardedLlmClient c =
                guarded(
                        r -> {
                            calls.incrementAndGet();
                            return GOOD;
                        },
                        null,
                        1,
                        clock);
        c.assess(REQUEST);
        AssessmentRequest other =
                new AssessmentRequest("F-2", "pyyaml", "x", Set.of("load"), REQUEST.snippets());
        Assessment spent = c.assess(other);
        assertEquals(Reachability.UNKNOWN, spent.reachability());
        assertTrue(spent.explanation().contains("budget"));
        assertEquals(1, calls.get());
        clock.now = clock.now.plus(Duration.ofDays(1));
        assertEquals(GOOD, c.assess(other));
        assertEquals(1, c.callsToday());
    }

    @Test
    void t64_unverifiedEvidenceIsDowngraded() {
        Assessment[] lies = {
            new Assessment(
                    Reachability.REACHABLE,
                    Optional.of(new Evidence("app/other.py", 3)),
                    Set.of(),
                    "x"),
            new Assessment(
                    Reachability.REACHABLE,
                    Optional.of(new Evidence("app/main.py", 99)),
                    Set.of(),
                    "x"),
            new Assessment(
                    Reachability.REACHABLE,
                    Optional.of(new Evidence("app/main.py", 1)),
                    Set.of(),
                    "x"),
        };
        for (Assessment lie : lies) {
            Assessment a = guarded(r -> lie, null, 10, new MutableClock()).assess(REQUEST);
            assertEquals(Reachability.UNKNOWN, a.reachability(), lie.toString());
        }
    }

    @Test
    void t64_failuresAreNotCached() {
        AtomicInteger calls = new AtomicInteger();
        GuardedLlmClient c =
                guarded(
                        r -> {
                            if (calls.incrementAndGet() == 1) {
                                throw new ServiceException("blip", null);
                            }
                            return GOOD;
                        },
                        null,
                        10,
                        new MutableClock());
        assertEquals(Reachability.UNKNOWN, c.assess(REQUEST).reachability());
        assertEquals(GOOD, c.assess(REQUEST));
    }

    @Test
    void nfr8_eachFailureIsLoggedButNotAnUnsureAnswer() {
        Logger log = (Logger) LoggerFactory.getLogger(GuardedLlmClient.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        try {
            LlmClient refused =
                    r -> {
                        throw new ServiceException("Gemini returned status 403", null);
                    };
            LlmClient garbled =
                    r -> {
                        throw new LlmFormatException("untrusted reply text");
                    };
            guarded(refused, garbled, 10, new MutableClock()).assess(REQUEST);
            assertEquals(
                    List.of(
                            "Model service failed: Gemini returned status 403",
                            "No model verdict: the model reply was malformed"),
                    lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
            lines.list.clear();
            Assessment unsure =
                    new Assessment(Reachability.UNKNOWN, Optional.empty(), Set.of(), "not sure");
            guarded(r -> unsure, null, 10, new MutableClock()).assess(REQUEST);
            assertEquals(List.of(), lines.list);
        } finally {
            log.detachAppender(lines);
        }
    }
}
