package io.supplyguard.agent;

import io.supplyguard.core.ActionResult;
import io.supplyguard.core.Command;
import io.supplyguard.core.Finding;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.SendAlert;
import java.io.PrintWriter;
import java.util.Objects;
import java.util.Optional;

/**
 * Prints each command instead of performing it, for offline demonstrations.
 *
 * <p>Thread safety: each line is written while holding the writer's own lock, so lines from
 * different workers never interleave.
 */
public final class ConsoleAdapter implements ActionAdapter {
    private final PrintWriter out;

    /**
     * Creates an adapter that prints to out.
     *
     * @param out where lines go
     * @throws NullPointerException if out is null
     * @requires true
     * @ensures nothing is written yet
     */
    public ConsoleAdapter(PrintWriter out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    /**
     * Prints one line describing the command.
     *
     * @param command what to do
     * @param finding the finding it is about
     * @return SUCCEEDED, without a link
     * @requires command.findingId().equals(finding.id())
     * @ensures exactly one line is printed
     */
    @Override
    public ActionResult perform(Command command, Finding finding) {
        String channel = command instanceof SendAlert a ? "(" + a.channel() + ")" : "";
        String line =
                String.format(
                        "%-19s %-14s %-9s %s@%s %s %s",
                        command.type() + channel,
                        finding.repo(),
                        finding.advisoryId(),
                        finding.dependency().name(),
                        finding.dependency().version(),
                        finding.severity(),
                        finding.reachability());
        synchronized (out) {
            out.println(line);
        }
        return new ActionResult(command, Outcome.SUCCEEDED, Optional.empty(), "printed");
    }
}
