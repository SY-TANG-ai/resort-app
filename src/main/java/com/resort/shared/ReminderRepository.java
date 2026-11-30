package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * reminder 表和「该发提醒的订单」查询（Owner：成员 3）。
 * 每次发信尝试插一行（SENT 或 FAILED），所以 hasSent / attemptCount 直接数行。
 */
@Repository
public class ReminderRepository {

    /** 一张需要发提醒的订单，带上收件人信息。 */
    public record DueBooking(int bookingId, String bookingNumber, String guestName, String guestEmail,
                             String roomType, LocalDate checkIn, LocalDate checkOut, int roomCount) {
    }

    private final JdbcTemplate jdbc;

    public ReminderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 在 checkInDate 入住、状态仍是 RESERVED 的订单（已取消 / 已入住的不提醒），按订单 ID 排序。 */
    public List<DueBooking> findDueBookings(LocalDate checkInDate) {
        return jdbc.query("SELECT b.booking_id, b.booking_number, g.name, g.email, b.room_type, "
                        + "b.check_in, b.check_out, b.room_count FROM booking b "
                        + "JOIN guest g ON g.guest_id = b.guest_id "
                        + "WHERE b.status = 'RESERVED' AND b.check_in = ? ORDER BY b.booking_id",
                (rs, rowNum) -> new DueBooking(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getDate(6).toLocalDate(), rs.getDate(7).toLocalDate(), rs.getInt(8)),
                Date.valueOf(checkInDate));
    }

    public boolean hasSent(int bookingId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM reminder WHERE booking_id = ? AND delivery_status = 'SENT'",
                Integer.class, bookingId);
        return count != null && count > 0;
    }

    /** 这张订单一共试过几次（SENT + FAILED）。 */
    public int attemptCount(int bookingId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM reminder WHERE booking_id = ?", Integer.class, bookingId);
        return count == null ? 0 : count;
    }

    /** 记一次发信结果，返回新行的 reminder_id。主键规则与其他表一致：MAX + 1。 */
    public int insertDelivery(int bookingId, LocalDate sendDate, ReminderDeliveryStatus status, LocalDateTime attemptedAt) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(reminder_id), 0) FROM reminder", Integer.class);
        int id = (max == null ? 0 : max) + 1;
        jdbc.update("INSERT INTO reminder (reminder_id, booking_id, send_date, delivery_status, attempted_at) "
                        + "VALUES (?, ?, ?, ?, ?)",
                id, bookingId, Date.valueOf(sendDate), status.name(), Timestamp.valueOf(attemptedAt));
        return id;
    }

    public List<Reminder> findByBooking(int bookingId) {
        return jdbc.query("SELECT reminder_id, booking_id, send_date, delivery_status, attempted_at FROM reminder "
                        + "WHERE booking_id = ? ORDER BY reminder_id",
                (rs, rowNum) -> {
                    Timestamp at = rs.getTimestamp(5);
                    return new Reminder(rs.getInt(1), rs.getInt(2), rs.getDate(3).toLocalDate(),
                            ReminderDeliveryStatus.valueOf(rs.getString(4)), at == null ? null : at.toLocalDateTime());
                },
                bookingId);
    }
}
