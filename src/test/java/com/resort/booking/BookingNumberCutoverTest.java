package com.resort.booking;

import com.resort.shared.BookingNumberMigration;
import com.resort.shared.BookingNumberProtection;
import com.resort.shared.BookingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class BookingNumberCutoverTest {

    @Test
    void legacyReferencesSurviveCutoverAndSequenceUsesTheLargestSuffix() {
        Fixture f = fixture();
        new ResourceDatabasePopulator(new FileSystemResource("sql/seed.sql")).execute(f.source());
        f.jdbc().execute("ALTER TABLE booking ADD booking_number VARCHAR(30) UNIQUE");
        f.jdbc().update("UPDATE booking SET booking_number = 'R20261209001' WHERE booking_id = 1");
        f.jdbc().update("UPDATE booking SET booking_number = 'R20261209003' WHERE booking_id = 2");
        f.jdbc().update("DELETE FROM booking_number_import");

        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("migration",
                Map.of("BOOKING_NUMBER_MIGRATE_LEGACY", true)));
        new BookingNumberMigration(f.jdbc(), f.tx(), f.bookings(), f.numbers(), environment).initialize();

        assertEquals(2, f.bookings().findByNumber("R20261209003").orElseThrow().getBookingId());
        assertEquals(4L, f.next(LocalDate.of(2026, 12, 9)));
        assertEquals(1L, f.next(LocalDate.of(2026, 12, 10)));
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> f.jdbc().queryForList("SELECT booking_number FROM booking"));
        assertEquals(2, f.jdbc().queryForObject("SELECT COUNT(*) FROM booking WHERE booking_number_encrypted IS NOT NULL", Integer.class));
    }

    @Test
    void concurrentAllocationIsUniqueAndRollbackDoesNotCreateAnOrderNumberGap() throws Exception {
        Fixture f = fixture();
        LocalDate date = LocalDate.of(2026, 12, 11);
        f.jdbc().update("INSERT INTO booking_sequence VALUES (?, 998)", java.sql.Date.valueOf(date));
        var pool = Executors.newFixedThreadPool(4);
        try {
            var jobs = IntStream.range(0, 8).mapToObj(n -> (Callable<Long>) () -> f.next(date)).toList();
            var allocated = new HashSet<Long>();
            for (var result : pool.invokeAll(jobs)) allocated.add(result.get());
            assertEquals(IntStream.rangeClosed(999, 1006).mapToObj(n -> (long) n).collect(java.util.stream.Collectors.toSet()), allocated);
        } finally {
            pool.shutdownNow();
        }
        f.tx().executeWithoutResult(status -> {
            assertEquals(1007, f.bookings().nextSequence(date));
            status.setRollbackOnly();
        });
        var restarted = new BookingRepository(new JdbcTemplate(f.source()), f.numbers());
        long resumed = f.tx().execute(status -> restarted.nextSequence(date));
        assertEquals(1007L, resumed);
    }

    private Fixture fixture() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new FileSystemResource("sql/schema.sql")).execute(source);
        var jdbc = new JdbcTemplate(source);
        var numbers = new BookingNumberProtection(new StandardEnvironment());
        return new Fixture(source, jdbc, new TransactionTemplate(new DataSourceTransactionManager(source)),
                numbers, new BookingRepository(jdbc, numbers));
    }

    private record Fixture(DriverManagerDataSource source, JdbcTemplate jdbc, TransactionTemplate tx,
                           BookingNumberProtection numbers, BookingRepository bookings) {
        long next(LocalDate day) { return tx.execute(status -> bookings.nextSequence(day)); }
    }
}
