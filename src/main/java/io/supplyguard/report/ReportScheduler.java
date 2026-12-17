package io.supplyguard.report;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.Channel;
import io.supplyguard.core.ServiceException;
import io.supplyguard.core.Severity;
import io.supplyguard.notifier.Message;
import io.supplyguard.notifier.Notifier;
import io.supplyguard.store.Database;
import io.supplyguard.store.Reports;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Makes the daily report (FR-18, UC-4, T8.5). The report for a date is due at the configured time
 * on the next day. Each call makes every due report not yet made, oldest first, at most {@link
 * #MAX_CATCH_UP} after a long stop. A date is claimed in the database before anything is sent, so
 * firing twice, or two processes, still give one report per date. If making a report fails, its
 * claim is released and the next call tries again; messages already stored for it are not stored
 * twice, because their keys repeat. A process killed between the claim and the report still loses
 * that date; {@link #writeNow} can make it by hand. Each report is saved to a file and sent to the
 * configured channels: the full text to GitHub and the summary to Slack.
 *
 * <p>Thread safety: meant for one scheduler thread; the stores are thread-safe.
 */
public final class ReportScheduler {
    /** Most missed dates caught up in one call. */
    static final int MAX_CATCH_UP = 7;

    private final Database db;
    private final Notifier notifier;
    private final Path dir;
    private final AppConfig.Report settings;
    private final Clock clock;
    private final Reports reports;

    /**
     * Creates the scheduler.
     *
     * @param db the database
     * @param notifier sends reports, normally through the outbox
     * @param dir where report files are saved
     * @param settings time, zone and channels
     * @param clock current time
     * @throws NullPointerException if an argument is null
     * @requires db is open
     * @ensures nothing is made yet
     */
    public ReportScheduler(
            Database db, Notifier notifier, Path dir, AppConfig.Report settings, Clock clock) {
        this.db = Objects.requireNonNull(db, "db");
        this.notifier = Objects.requireNonNull(notifier, "notifier");
        this.dir = Objects.requireNonNull(dir, "dir");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.reports = new Reports(db);
    }

    /**
     * Makes every due report not yet made.
     *
     * @return the dates reported in this call, oldest first
     * @throws ServiceException if a report file cannot be written; that date is tried again at the
     *     next call
     * @requires true
     * @ensures each returned date was reported exactly once over all calls
     */
    public List<LocalDate> runDue() {
        ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), settings.timezone());
        LocalDate lastDue =
                now.toLocalTime().isBefore(settings.time())
                        ? now.toLocalDate().minusDays(2)
                        : now.toLocalDate().minusDays(1);
        Optional<LocalDate> latest = reports.latest();
        LocalDate first = latest.map(d -> d.plusDays(1)).orElse(now.toLocalDate().minusDays(1));
        if (first.isBefore(lastDue.minusDays(MAX_CATCH_UP - 1))) {
            first = lastDue.minusDays(MAX_CATCH_UP - 1);
        }
        List<LocalDate> done = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(lastDue); d = d.plusDays(1)) {
            if (reports.claim(d)) {
                try {
                    publish(d);
                } catch (RuntimeException e) {
                    reports.release(d);
                    throw e;
                }
                done.add(d);
            }
        }
        return List.copyOf(done);
    }

    /**
     * Makes and saves a report now, whether or not one was made before, without sending it.
     *
     * @param date the date
     * @return the saved file
     * @throws ServiceException if the file cannot be written
     * @requires date is not null
     * @ensures the file holds the report for date
     */
    public Path writeNow(LocalDate date) {
        return save(DailyReport.build(db, date, settings.timezone()));
    }

    private void publish(LocalDate date) {
        DailyReport r = DailyReport.build(db, date, settings.timezone());
        save(r);
        for (String name : settings.channels()) {
            Channel ch = Channel.valueOf(name.toUpperCase(Locale.ROOT));
            String body = ch == Channel.SLACK ? r.summary() : r.markdown();
            notifier.send(
                    ch,
                    new Message(
                            "report|" + date + "|" + name,
                            Severity.LOW,
                            "Daily report " + date,
                            body));
        }
    }

    private Path save(DailyReport r) {
        try {
            Files.createDirectories(dir);
            Path file = dir.resolve(r.date() + ".md");
            Files.writeString(file, r.markdown(), StandardCharsets.UTF_8);
            return file;
        } catch (IOException e) {
            throw new ServiceException("Cannot write the report file", e);
        }
    }
}
