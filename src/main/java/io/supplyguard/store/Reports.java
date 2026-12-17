package io.supplyguard.store;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Remembers which daily reports were made, so each date gets exactly one (T8.5).
 *
 * <p>Abstraction function: AF(table reports) = the set of dates already reported.
 *
 * <p>Rep invariant: dates are unique.
 *
 * <p>Safety from rep exposure: only immutable values are returned.
 *
 * <p>Thread safety: every public method runs with the {@link Database} lock held.
 */
public final class Reports {
    private final Database db;

    /**
     * Creates the store.
     *
     * @param db the open database
     * @throws NullPointerException if db is null
     * @requires db is open
     * @ensures the store shares db's lock with the other stores
     */
    public Reports(Database db) {
        this.db = Objects.requireNonNull(db, "db");
    }

    /**
     * Claims a date, so only one caller makes its report.
     *
     * @param date the report date
     * @return true if this call claimed it, false if it was claimed before
     * @throws NullPointerException if date is null
     * @requires true
     * @ensures the date is claimed; committed before return
     */
    public boolean claim(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement(
                                    "INSERT OR IGNORE INTO reports(report_date,created_at) VALUES(?,?)")) {
                        ps.setString(1, date.toString());
                        ps.setLong(2, db.now().toEpochMilli());
                        return ps.executeUpdate() == 1;
                    }
                });
    }

    /**
     * Gives a claimed date back, because its report could not be made.
     *
     * @param date the report date
     * @throws NullPointerException if date is null
     * @requires the caller claimed date
     * @ensures the date can be claimed again; committed before return
     */
    public void release(LocalDate date) {
        Objects.requireNonNull(date, "date");
        db.inTransaction(
                c -> {
                    try (PreparedStatement ps =
                            c.prepareStatement("DELETE FROM reports WHERE report_date=?")) {
                        ps.setString(1, date.toString());
                        ps.executeUpdate();
                    }
                    return null;
                });
    }

    /**
     * Gives the latest reported date.
     *
     * @return the latest date, if any report was made
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<LocalDate> latest() {
        return db.locked(
                c -> {
                    try (PreparedStatement ps =
                                    c.prepareStatement("SELECT MAX(report_date) FROM reports");
                            ResultSet rs = ps.executeQuery()) {
                        String d = rs.next() ? rs.getString(1) : null;
                        return d == null
                                ? Optional.<LocalDate>empty()
                                : Optional.of(LocalDate.parse(d));
                    }
                });
    }

    /**
     * Counts reported dates.
     *
     * @return how many dates have a report
     * @requires true
     * @ensures nothing is mutated
     */
    public long count() {
        return db.locked(
                c -> {
                    try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM reports");
                            ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? rs.getLong(1) : 0L;
                    }
                });
    }
}
