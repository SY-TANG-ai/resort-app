package com.resort.shared;

import com.resort.shared.ReminderRepository.DueBooking;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ReminderRepository 的组件测试（测试阶段 2，@JdbcTest + H2，方法后回滚）。 */
@JdbcTest
@ActiveProfiles("test")
@Import({ReminderRepository.class, com.resort.shared.BookingNumberProtection.class})
@Sql(scripts = "classpath:db/schema.sql")
class ReminderRepositoryTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
    private static final LocalDate TOMORROW = LocalDate.of(2026, 12, 1);

    @Autowired
    private ReminderRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void givenBookings() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (1, '王舒仪', 'ID-1', '138', 'rose@example.com')");
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (2, '李雷', 'ID-2', '139', 'lilei@example.com')");
        booking(10, "R-TOMORROW", 1, "RESERVED", TOMORROW);
        booking(11, "R-CANCELLED", 2, "CANCELLED", TOMORROW);
        booking(12, "R-CHECKED-IN", 2, "CHECKED_IN", TOMORROW);
        booking(13, "R-LATER", 2, "RESERVED", TOMORROW.plusDays(1));
        booking(14, "R-TOMORROW-2", 2, "RESERVED", TOMORROW);
    }

    @Test
    @DisplayName("TC-FR-04：只选明天入住且仍是 RESERVED 的订单，带出客人邮箱，按订单 ID 排序")
    void dueBookingsAreReservedAndCheckInTomorrow() {
        List<DueBooking> due = repository.findDueBookings(TOMORROW);

        assertEquals(List.of("R-TOMORROW", "R-TOMORROW-2"), due.stream().map(DueBooking::bookingNumber).toList());
        assertEquals("rose@example.com", due.get(0).guestEmail());
        assertEquals("王舒仪", due.get(0).guestName());
        assertEquals(TOMORROW, due.get(0).checkIn());
    }

    @Test
    @DisplayName("DS-RUN-05：每次尝试插一行；attemptCount 数全部行，hasSent 只看 SENT")
    void deliveriesAreCountedPerAttempt() {
        assertEquals(0, repository.attemptCount(10));
        assertFalse(repository.hasSent(10));

        int first = repository.insertDelivery(10, TODAY, ReminderDeliveryStatus.FAILED, LocalDateTime.of(2026, 11, 30, 9, 0));
        int second = repository.insertDelivery(10, TODAY, ReminderDeliveryStatus.FAILED, LocalDateTime.of(2026, 11, 30, 12, 0));
        assertEquals(2, repository.attemptCount(10));
        assertFalse(repository.hasSent(10));

        repository.insertDelivery(10, TODAY, ReminderDeliveryStatus.SENT, LocalDateTime.of(2026, 11, 30, 15, 0));
        assertTrue(repository.hasSent(10));
        assertEquals(3, repository.attemptCount(10));
        assertTrue(second > first, "主键由数据库自增分配，只要求单调递增、不要求连续");

        List<Reminder> history = repository.findByBooking(10);
        assertEquals(List.of(ReminderDeliveryStatus.FAILED, ReminderDeliveryStatus.FAILED, ReminderDeliveryStatus.SENT),
                history.stream().map(Reminder::getDeliveryStatus).toList());
        assertEquals(LocalDateTime.of(2026, 11, 30, 15, 0), history.get(2).getAttemptedAt());
        assertEquals(0, repository.attemptCount(14), "别的订单不受影响");
    }

    @Autowired
    private com.resort.shared.BookingNumberProtection bookingNumbers;

    private void booking(int id, String number, int guestId, String status, LocalDate checkIn) {
        jdbc.update("INSERT INTO booking (booking_id, booking_number_encrypted, booking_number_lookup, pii_key_version, guest_id, room_type, check_in, check_out, room_count, "
                        + "source, special_requests, total, status, created_at) VALUES (?, ?, ?, ?, ?, 'Deluxe', ?, ?, 1, 'WEB', '', 800, ?, "
                        + "TIMESTAMP '2026-11-20 10:00:00')",
                id, bookingNumbers.encrypt(id, number), bookingNumbers.lookup(number),
                com.resort.shared.BookingNumberProtection.KEY_VERSION, guestId, Date.valueOf(checkIn), Date.valueOf(checkIn.plusDays(2)), status);
    }
}
