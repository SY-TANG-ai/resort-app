package com.resort.shared;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

@Component
@DependsOnDatabaseInitialization
public class BookingNumberMigration {
    private static final Logger LOG = LoggerFactory.getLogger(BookingNumberMigration.class);
    private static final Pattern PUBLIC_REFERENCE = Pattern.compile("R([0-9]{8})([0-9]{3,})");

    private record Imported(int id, String number) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final BookingRepository bookings;
    private final BookingNumberProtection numbers;
    private final Environment environment;

    public BookingNumberMigration(JdbcTemplate jdbc, TransactionTemplate transaction, BookingRepository bookings,
                                  BookingNumberProtection numbers, Environment environment) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.bookings = bookings;
        this.numbers = numbers;
        this.environment = environment;
    }

    @PostConstruct
    public void initialize() {
        boolean legacy = Boolean.TRUE.equals(jdbc.query("SELECT * FROM booking WHERE 1 = 0", rows -> {
            var columns = rows.getMetaData();
            for (int column = 1; column <= columns.getColumnCount(); column++) {
                if ("booking_number".equalsIgnoreCase(columns.getColumnName(column))) return true;
            }
            return false;
        }));
        if (legacy && !environment.getProperty("BOOKING_NUMBER_MIGRATE_LEGACY", Boolean.class, false)) {
            throw new IllegalStateException("Legacy booking numbers require the offline booking number migration");
        }

        transaction.executeWithoutResult(status -> {
            if (legacy) importLegacy();
            List<Imported> fixtures = jdbc.query("SELECT booking_id, original_number FROM booking_number_import",
                    (row, index) -> new Imported(row.getInt(1), row.getString(2)));
            importRows(fixtures, true);
            jdbc.update("DELETE FROM booking_number_import");
        });

        // MySQL DDL commits implicitly. Run only after the verified backfill has committed.
        if (legacy) {
            jdbc.execute("ALTER TABLE booking DROP COLUMN booking_number");
            LOG.info("Verified booking number migration complete; legacy column dropped");
        }
    }

    private void importLegacy() {
        List<Imported> rows = jdbc.query("SELECT booking_id, booking_number FROM booking",
                (row, index) -> new Imported(row.getInt(1), row.getString(2)));
        importRows(rows, environment.getProperty("BOOKING_NUMBER_ALLOW_NONSTANDARD", Boolean.class, false));
    }

    private void importRows(List<Imported> rows, boolean allowNonstandard) {
        for (Imported row : rows) {
            var match = PUBLIC_REFERENCE.matcher(row.number());
            LocalDate date = null;
            long sequence = 0;
            if (match.matches()) {
                try {
                    date = LocalDate.parse(match.group(1), DateTimeFormatter.BASIC_ISO_DATE);
                    sequence = Long.parseLong(match.group(2));
                } catch (java.time.DateTimeException | NumberFormatException ignored) {
                    date = null;
                }
            }
            if (date == null || sequence < 1) {
                LOG.warn("Nonstandard booking reference on booking ID {}", row.id());
                if (!allowNonstandard) {
                    throw new IllegalStateException("Review nonstandard booking reference on booking ID " + row.id());
                }
            } else {
                jdbc.update("INSERT INTO booking_sequence (booking_date, last_sequence) VALUES (?, ?) "
                                + "ON DUPLICATE KEY UPDATE last_sequence = GREATEST(last_sequence, ?)",
                        Date.valueOf(date), sequence, sequence);
            }
            bookings.storeNumber(row.id(), row.number());
            Boolean verified = jdbc.queryForObject("SELECT booking_number_encrypted, booking_number_lookup, pii_key_version "
                            + "FROM booking WHERE booking_id = ?", (stored, index) ->
                            row.number().equals(numbers.read(stored, row.id()))
                                    && Arrays.equals(numbers.lookup(row.number()), stored.getBytes("booking_number_lookup")),
                    row.id());
            if (!Boolean.TRUE.equals(verified)) throw new IllegalStateException("Booking number verification failed");
        }
    }
}
