package io.supplyguard.llm;

import io.supplyguard.core.Reachability;
import io.supplyguard.core.ServiceException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps model clients with the safeguards of FR-9 and NFR-3: a daily call budget, a time limit, a
 * fallback client, a cache, and a check that cited evidence really shows the vulnerable call. It
 * never throws for a model failure: every failure becomes an UNKNOWN assessment with no proposed
 * action, so a broken or hostile model can only make the agent more careful. Each failure is
 * logged, so a wrong key does not look like a model that is unsure.
 *
 * <p>Abstraction function: a gate in front of {@code clients} in order, which has spent {@code
 * calls} of {@code budget} calls on day {@code day} (UTC), and remembers verified answers in {@code
 * cache}.
 *
 * <p>Rep invariant: clients is not empty; budget &gt;= 1; 0 &lt;= calls &lt;= budget; timeout is
 * positive; cache holds at most {@link #CACHE_LIMIT} entries.
 *
 * <p>Safety from rep exposure: all fields are private; clients is an unmodifiable list; only
 * immutable assessments leave the object.
 *
 * <p>Thread safety: calls and day are guarded by {@code this}; the cache is a concurrent map. Model
 * calls happen outside the lock, so slow calls do not block one another.
 */
public final class GuardedLlmClient implements LlmClient {
    /** Most cached answers; the cache is cleared when full. */
    static final int CACHE_LIMIT = 1_000;

    private static final Logger LOG = LoggerFactory.getLogger(GuardedLlmClient.class);

    private final List<LlmClient> clients;
    private final int budget;
    private final Duration timeout;
    private final Clock clock;
    private final Map<String, Assessment> cache = new ConcurrentHashMap<>();
    private LocalDate day;
    private int calls;

    /**
     * Creates the guard.
     *
     * @param primary the client asked first
     * @param fallback the client asked when the first fails
     * @param dailyBudget most model calls per UTC day, counting fallback calls
     * @param timeout longest wait for one call
     * @param clock source of the current day
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if dailyBudget is below 1 or timeout is not positive
     * @requires true
     * @ensures callsToday() is 0
     */
    public GuardedLlmClient(
            LlmClient primary,
            Optional<LlmClient> fallback,
            int dailyBudget,
            Duration timeout,
            Clock clock) {
        List<LlmClient> list = new ArrayList<>();
        list.add(Objects.requireNonNull(primary, "primary"));
        fallback.ifPresent(list::add);
        this.clients = List.copyOf(list);
        if (dailyBudget < 1) {
            throw new IllegalArgumentException("dailyBudget must be at least 1");
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.budget = dailyBudget;
        this.timeout = timeout;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.day = today();
        checkRep();
    }

    /**
     * Asks the clients in order, within the budget and time limit.
     *
     * @param request the finding and code
     * @return a verified assessment, or UNKNOWN with no proposed action and the reason in its
     *     explanation
     * @throws NullPointerException if request is null
     * @requires true
     * @ensures no model failure escapes; callsToday() rises by the number of calls made
     */
    @Override
    public Assessment assess(AssessmentRequest request) {
        Objects.requireNonNull(request, "request");
        String key = key(request);
        Assessment cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        String reason = "no model configured";
        for (LlmClient client : clients) {
            if (!spend()) {
                LOG.warn("No model call: the daily budget of {} is spent", budget);
                return unknown("the daily model budget is spent");
            }
            try {
                Assessment answer = verify(request, call(client, request));
                if (cache.size() >= CACHE_LIMIT) {
                    cache.clear();
                }
                cache.put(key, answer);
                return answer;
            } catch (TimeoutException e) {
                reason = "the model did not answer in time";
            } catch (LlmFormatException e) {
                reason = "the model reply was malformed";
            } catch (ServiceException e) {
                // Our clients' messages name the status or address, never a header or key.
                reason = "the model service failed";
                LOG.warn("Model service failed: {}", e.getMessage());
                continue;
            } catch (RuntimeException e) {
                reason = "the model client failed unexpectedly";
            }
            // Only the reason: a reply or an unexpected message may hold untrusted text.
            LOG.warn("No model verdict: {}", reason);
        }
        return unknown(reason);
    }

    /**
     * Tells how many calls were made today.
     *
     * @return calls since the start of the current UTC day
     * @requires true
     * @ensures the result is between 0 and the budget
     */
    public synchronized int callsToday() {
        roll();
        return calls;
    }

    private synchronized boolean spend() {
        roll();
        if (calls >= budget) {
            return false;
        }
        calls++;
        checkRep();
        return true;
    }

    private void roll() {
        LocalDate now = today();
        if (!now.equals(day)) {
            day = now;
            calls = 0;
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private Assessment call(LlmClient client, AssessmentRequest request) throws TimeoutException {
        CompletableFuture<Assessment> future = new CompletableFuture<>();
        Thread worker =
                Thread.ofVirtual()
                        .name("llm-call")
                        .start(
                                () -> {
                                    try {
                                        future.complete(client.assess(request));
                                    } catch (RuntimeException e) {
                                        future.completeExceptionally(e);
                                    }
                                });
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            worker.interrupt();
            throw e;
        } catch (InterruptedException e) {
            worker.interrupt();
            Thread.currentThread().interrupt();
            throw new ServiceException("Interrupted while waiting for the model", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            throw new ServiceException("The model client failed", e.getCause());
        }
    }

    /** Downgrades a reachable claim whose cited line does not show a vulnerable call. */
    private static Assessment verify(AssessmentRequest request, Assessment answer) {
        if (answer.reachability() != Reachability.REACHABLE) {
            return answer;
        }
        var evidence = answer.evidence().orElseThrow();
        String code = request.snippets().get(evidence.file());
        if (code == null) {
            return unknown("the model cited a file it was not shown");
        }
        String[] lines = code.split("\n", -1);
        if (evidence.line() > lines.length) {
            return unknown("the model cited a line that does not exist");
        }
        String line = lines[evidence.line() - 1];
        Set<String> functions = request.vulnerableFunctions();
        boolean shows =
                functions.isEmpty()
                        || functions.stream()
                                .anyMatch(
                                        f ->
                                                Pattern.compile("\\b" + Pattern.quote(f) + "\\b")
                                                        .matcher(line)
                                                        .find());
        if (!shows) {
            return unknown("the cited line does not use a vulnerable function");
        }
        return answer;
    }

    private static Assessment unknown(String reason) {
        return new Assessment(
                Reachability.UNKNOWN, Optional.empty(), Set.of(), "No model verdict: " + reason);
    }

    private static String key(AssessmentRequest r) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            update(d, r.findingId());
            update(d, r.packageName());
            update(d, r.advisorySummary());
            for (String f : new TreeSet<>(r.vulnerableFunctions())) {
                update(d, f);
            }
            for (var e : new TreeMap<>(r.snippets()).entrySet()) {
                update(d, e.getKey());
                update(d, e.getValue());
            }
            return HexFormat.of().formatHex(d.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }

    private static void update(MessageDigest d, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        d.update(Integer.toString(b.length).getBytes(StandardCharsets.UTF_8));
        d.update((byte) ':');
        d.update(b);
    }

    private synchronized void checkRep() {
        assert !clients.isEmpty();
        assert budget >= 1 && calls >= 0 && calls <= budget;
        assert cache.size() <= CACHE_LIMIT;
    }
}
