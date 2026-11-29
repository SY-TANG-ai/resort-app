package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * booking / booking_night 两张表的存取（Customer 域，阶段 A）。
 * 只用 JdbcTemplate 写 SQL，SQL 与 sql/schema.sql、DS §3.3 逐列对应。
 *
 * 分工边界（DS §4.1、契约 §1.5）：
 *  - 防超售靠 booking_night 的 UNIQUE(room_id, stay_date)：insertNights 让唯一键决定并发胜者，
 *    冲突由上层 BookingService 在同一个事务里回滚整单并转成 ROOM_UNAVAILABLE（阶段 B）。
 *  - 15 分钟未付取消的判定条件（状态 + 未处理付款 + created_at）在本类的 findExpiredUnpaid。
 *  - 本类不做计价、不发通知、不查网关，那些属于 Service 层。
 */
@Repository
public class BookingRepository {

    private static final String COLUMNS =
            "booking_id, booking_number, guest_id, room_type, check_in, check_out, "
                    + "room_count, source, special_requests, total, status, created_at";

    /** 与 booking 表 join 时用带别名的列名，避免 guest_id 等同名列歧义。 */
    private static final String QUALIFIED_COLUMNS =
            "b.booking_id, b.booking_number, b.guest_id, b.room_type, b.check_in, b.check_out, "
                    + "b.room_count, b.source, b.special_requests, b.total, b.status, b.created_at";

    private static final RowMapper<Booking> ROW_MAPPER = (rs, rowNum) -> {
        Booking booking = new Booking();
        booking.setBookingId(rs.getInt("booking_id"));
        booking.setBookingNumber(rs.getString("booking_number"));
        booking.setGuestId(rs.getInt("guest_id"));
        booking.setRoomType(rs.getString("room_type"));
        booking.setCheckIn(rs.getDate("check_in").toLocalDate());
        booking.setCheckOut(rs.getDate("check_out").toLocalDate());
        booking.setRoomCount(rs.getInt("room_count"));
        booking.setSource(rs.getString("source"));
        booking.setSpecialRequests(rs.getString("special_requests"));
        booking.setTotal(rs.getInt("total"));
        booking.setStatus(BookingStatus.valueOf(rs.getString("status")));
        booking.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return booking;
    };

    private final JdbcTemplate jdbc;

    public BookingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 下一个 booking_id。schema 不用 AUTO_INCREMENT（兼容 H2/MySQL 方言），所以由应用显式分配。 */
    public int nextId() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(booking_id), 0) FROM booking", Integer.class);
        return (max == null ? 0 : max) + 1;
    }

    public void insertBooking(Booking booking) {
        jdbc.update("INSERT INTO booking (booking_id, booking_number, guest_id, room_type, check_in, check_out, "
                        + "room_count, source, special_requests, total, status, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                booking.getBookingId(), booking.getBookingNumber(), booking.getGuestId(), booking.getRoomType(),
                Date.valueOf(booking.getCheckIn()), Date.valueOf(booking.getCheckOut()), booking.getRoomCount(),
                booking.getSource(), booking.getSpecialRequests(), booking.getTotal(), booking.getStatus().name(),
                Timestamp.valueOf(booking.getCreatedAt()));
    }

    /** 一个事务里插入整单的全部房晚；任一 (room_id, stay_date) 冲突即抛异常，由上层回滚整单。 */
    public void insertNights(List<BookingNight> nights) {
        jdbc.batchUpdate("INSERT INTO booking_night (booking_id, room_id, stay_date) VALUES (?, ?, ?)",
                nights, nights.size(), (ps, night) -> {
                    ps.setInt(1, night.getBookingId());
                    ps.setInt(2, night.getRoomId());
                    ps.setDate(3, Date.valueOf(night.getStayDate()));
                });
    }

    public Optional<Booking> findByNumber(String bookingNumber) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking WHERE booking_number = ?", ROW_MAPPER, bookingNumber)
                .stream().findFirst();
    }

    /** 按主键查；AmountDue 的按 bookingID 查总价走这条（契约 §1.5 第 3 条：金额只存 booking.total）。 */
    public Optional<Booking> findById(int bookingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking WHERE booking_id = ?", ROW_MAPPER, bookingId)
                .stream().findFirst();
    }

    /** 该订单已占用的房间（去重、room_id 升序）：延住时按同一批房间申请新增房晚（契约 §1.5 第 7 条）。 */
    public List<Integer> findDistinctRoomIds(int bookingId) {
        return jdbc.queryForList("SELECT DISTINCT room_id FROM booking_night WHERE booking_id = ? ORDER BY room_id",
                Integer.class, bookingId);
    }

    /** 订单号当天序号用：统计有多少个订单号以该前缀开头（契约 §1.5 第 8 条）。 */
    public int countByNumberPrefix(String prefix) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE booking_number LIKE ?",
                Integer.class, prefix + "%");
        return count == null ? 0 : count;
    }

    public boolean existsByNumber(String bookingNumber) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking WHERE booking_number = ?",
                Integer.class, bookingNumber);
        return count != null && count > 0;
    }

    /** 订单号与证件号必须同时对上（契约 §1.5/C-10）：任一不符都返回空，不区分哪项错。 */
    public Optional<Booking> findByNumberAndIdentity(String bookingNumber, String identityNumber) {
        return jdbc.query("SELECT " + QUALIFIED_COLUMNS
                        + " FROM booking b JOIN guest g ON g.guest_id = b.guest_id "
                        + "WHERE b.booking_number = ? AND g.identity_number = ?",
                ROW_MAPPER, bookingNumber, identityNumber)
                .stream().findFirst();
    }

    public List<Booking> list() {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking ORDER BY created_at DESC, booking_id DESC", ROW_MAPPER);
    }

    public void updateStatus(int bookingId, BookingStatus status) {
        jdbc.update("UPDATE booking SET status = ? WHERE booking_id = ?", status.name(), bookingId);
    }

    public void updateCheckOut(int bookingId, LocalDate newCheckOut) {
        jdbc.update("UPDATE booking SET check_out = ? WHERE booking_id = ?", Date.valueOf(newCheckOut), bookingId);
    }

    /** 取消 / 改期时释放房晚（booking_night 有 ON DELETE CASCADE，这里显式删以便测试断言影响行数）。 */
    public void deleteNights(int bookingId) {
        jdbc.update("DELETE FROM booking_night WHERE booking_id = ?", bookingId);
    }

    /**
     * 15 分钟未付自动取消的候选（契约 §6.3）：RESERVED + created_at 不晚于 before + 没有任何 is_processed=1 的付款。
     * before = now - 15min，用 <= 使「整整满 15 分钟」即视为过期（阶段 3 边界测试锁定 14:59 不取消 / 15:00 取消）。
     * 真正取消前还要由 BookingExpiryService 主动 query 一次网关，这里只负责筛选。
     */
    public List<Booking> findExpiredUnpaid(LocalDateTime before) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking "
                        + "WHERE status = 'RESERVED' AND created_at <= ? "
                        + "AND NOT EXISTS (SELECT 1 FROM payment p "
                        + "WHERE p.booking_id = booking.booking_id AND p.is_processed = 1) "
                        + "ORDER BY created_at",
                ROW_MAPPER, Timestamp.valueOf(before));
    }
}
