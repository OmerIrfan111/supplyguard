package io.supplyguard.actions;

import io.supplyguard.agent.ActionAdapter;
import io.supplyguard.core.ActionResult;
import io.supplyguard.core.Channel;
import io.supplyguard.core.Command;
import io.supplyguard.core.Decision;
import io.supplyguard.core.Evidence;
import io.supplyguard.core.Finding;
import io.supplyguard.core.OpenFixPr;
import io.supplyguard.core.OpenTicket;
import io.supplyguard.core.Outcome;
import io.supplyguard.core.SendAlert;
import io.supplyguard.core.WriteLog;
import io.supplyguard.github.GitHubClient;
import io.supplyguard.notifier.Message;
import io.supplyguard.notifier.Notifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Carries out commands on GitHub and through notifiers (FR-15 to FR-17, UC-1 to UC-3).
 *
 * <ul>
 *   <li>Fix PR: runs {@link FixPrFlow}. If no version passes its tests, it opens a ticket, alerts,
 *       and reports FAILED with every attempt in the detail (T7.5).
 *   <li>Ticket: opens one issue per finding, found again by a hidden marker after a crash (T7.7).
 *   <li>Alert: sends a message that says what happened, why and which rule (NFR-9).
 *   <li>Log: nothing outside; the audit row is the record.
 * </ul>
 *
 * <p>Thread safety: no mutable state of its own; the collaborators are thread-safe.
 */
public final class GitHubActionAdapter implements ActionAdapter {
    private static final Logger LOG = LoggerFactory.getLogger(GitHubActionAdapter.class);

    private final GitHubClient github;
    private final FixPrFlow fixes;
    private final Notifier notifier;
    private final Function<Finding, List<String>> candidates;
    private final List<Channel> failureChannels;

    /**
     * Creates the adapter.
     *
     * @param github GitHub access
     * @param fixes the fix flow
     * @param notifier sends alerts
     * @param candidates safe upgrade versions for a finding, lowest first
     * @param failureChannels where to alert when no fix passes its tests
     * @throws NullPointerException if an argument is null
     * @requires true
     * @ensures nothing is done yet
     */
    public GitHubActionAdapter(
            GitHubClient github,
            FixPrFlow fixes,
            Notifier notifier,
            Function<Finding, List<String>> candidates,
            List<Channel> failureChannels) {
        this.github = Objects.requireNonNull(github, "github");
        this.fixes = Objects.requireNonNull(fixes, "fixes");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
        this.candidates = Objects.requireNonNull(candidates, "candidates");
        this.failureChannels = List.copyOf(failureChannels);
    }

    /**
     * Refuses to act without the decision, which every message must name.
     *
     * @param command what to do
     * @param finding the finding
     * @return never
     * @throws IllegalStateException always
     * @requires true
     * @ensures nothing is done
     */
    @Override
    public ActionResult perform(Command command, Finding finding) {
        throw new IllegalStateException("GitHub actions need the decision that chose them");
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link ActionAdapter}
     * @ensures as stated by {@link ActionAdapter}; nothing is merged or pushed to a default branch
     */
    @Override
    public ActionResult perform(Command command, Finding finding, Decision decision) {
        return switch (command) {
            case OpenFixPr c -> fix(c, finding, decision);
            case OpenTicket c -> {
                String url = ticket(finding, decision, "");
                yield new ActionResult(c, Outcome.SUCCEEDED, Optional.of(url), "ticket");
            }
            case SendAlert c -> {
                notifier.send(c.channel(), message(finding, decision, "Vulnerable dependency", ""));
                yield new ActionResult(
                        c,
                        Outcome.SUCCEEDED,
                        Optional.empty(),
                        "alert stored for delivery to " + c.channel());
            }
            case WriteLog c -> {
                LOG.info(
                        "Finding {} recorded ({}, {})",
                        finding.id(),
                        finding.severity(),
                        finding.reachability());
                yield new ActionResult(c, Outcome.SUCCEEDED, Optional.empty(), "logged");
            }
        };
    }

    private ActionResult fix(OpenFixPr c, Finding finding, Decision decision) {
        List<String> versions = candidates.apply(finding);
        FixPrFlow.Result r = fixes.open(finding, versions, decision);
        if (r.url().isPresent()) {
            return new ActionResult(c, Outcome.SUCCEEDED, r.url(), "fix: " + r.summary());
        }
        String why = "No upgrade could be opened: " + r.summary() + ".";
        String ticket = ticket(finding, decision, why);
        Message m = message(finding, decision, "Fix failed", why + "\nTicket: " + ticket);
        for (Channel ch : failureChannels) {
            notifier.send(ch, m);
        }
        return new ActionResult(c, Outcome.FAILED, Optional.of(ticket), why);
    }

    private String ticket(Finding f, Decision d, String extra) {
        String marker = "<!-- supplyguard:ticket:" + hash(f.id()) + " -->";
        Optional<String> existing = github.findByMarker(f.repo(), marker);
        if (existing.isPresent()) {
            return existing.get();
        }
        String body =
                explain(f, d) + (extra.isEmpty() ? "" : "\n" + extra + "\n") + "\n" + marker + "\n";
        return github.openIssue(
                f.repo(),
                f.severity()
                        + ": "
                        + f.dependency().name()
                        + " "
                        + f.dependency().version()
                        + " ("
                        + f.advisoryId()
                        + ")",
                body);
    }

    private static Message message(Finding f, Decision d, String what, String extra) {
        return new Message(
                f.id() + "|" + what,
                f.severity(),
                what
                        + ": "
                        + f.dependency().name()
                        + " "
                        + f.dependency().version()
                        + " in "
                        + f.repo(),
                explain(f, d) + (extra.isEmpty() ? "" : "\n" + extra));
    }

    private static String explain(Finding f, Decision d) {
        StringBuilder sb = new StringBuilder();
        sb.append(f.dependency().name())
                .append(' ')
                .append(f.dependency().version())
                .append(" is affected by ")
                .append(f.advisoryId())
                .append(".\n");
        sb.append("Severity ")
                .append(f.severity())
                .append(", reachability ")
                .append(f.reachability());
        if (!f.evidence().isEmpty()) {
            Evidence e = f.evidence().get(0);
            sb.append(" (").append(e.file()).append(':').append(e.line()).append(')');
        }
        f.fixedVersion().ifPresent(v -> sb.append(". Fixed in ").append(v));
        sb.append(".\nChosen by policy rule line ")
                .append(d.ruleLines().isEmpty() ? "default" : d.ruleLines().toString())
                .append(", policy ")
                .append(d.policyHash(), 0, 12)
                .append('.');
        return sb.toString();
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
