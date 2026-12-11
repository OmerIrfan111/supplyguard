package io.supplyguard.agent;

import io.supplyguard.core.ActionResult;
import io.supplyguard.core.ActionType;
import io.supplyguard.core.Command;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A mock adapter that remembers every command it performed, for tests and offline runs. Links it
 * returns use the reserved {@code .invalid} domain, so they can never point anywhere real.
 *
 * <p>Thread safety: the list is guarded by this object's lock; the counters are atomics.
 */
public final class RecordingAdapter implements ActionAdapter {
    private final List<Command> performed = new ArrayList<>();
    private final AtomicInteger failuresLeft = new AtomicInteger();
    private final AtomicInteger links = new AtomicInteger();

    /**
     * Creates an adapter that has performed nothing.
     *
     * @requires true
     * @ensures performed() is empty
     */
    public RecordingAdapter() {
        // nothing to set up
    }

    /**
     * Makes the next calls fail, to test retries.
     *
     * @param count how many of the next calls throw
     * @requires count is not negative
     * @ensures the next count calls to perform throw and record nothing
     */
    public void failNext(int count) {
        failuresLeft.set(count);
    }

    /**
     * Records the command.
     *
     * @param command what to do
     * @param finding the finding it is about
     * @return SUCCEEDED, with a fake link for a pull request or ticket
     * @throws IllegalStateException if a failure was requested with {@link #failNext}
     * @requires command.findingId().equals(finding.id())
     * @ensures command is added to performed() unless this call failed
     */
    @Override
    public ActionResult perform(Command command, Finding finding) {
        if (failuresLeft.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new IllegalStateException("simulated adapter failure");
        }
        synchronized (this) {
            performed.add(command);
        }
        boolean linked =
                command.type() == ActionType.OPEN_FIX_PR
                        || command.type() == ActionType.OPEN_TICKET;
        Optional<String> url =
                linked
                        ? Optional.of(
                                "https://mock.invalid/"
                                        + command.type().name().toLowerCase(java.util.Locale.ROOT)
                                        + "/"
                                        + links.incrementAndGet())
                        : Optional.empty();
        return new ActionResult(command, Outcome.SUCCEEDED, url, "recorded");
    }

    /**
     * Lists what was performed.
     *
     * @return the commands in the order performed, as an unmodifiable copy
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<Command> performed() {
        return List.copyOf(performed);
    }
}
