package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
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
            "booking_id, booking_number_encrypted, pii_key_version, guest_id, room_type, check_in, check_out, "
                    + "room_count, source, special_requests, total, status, created_at";

    /** 与 booking 表 join 时用带别名的列名，避免 guest_id 等同名列歧义。 */
    private static final String QUALIFIED_COLUMNS =
            "b.booking_id, b.booking_number_encrypted, b.pii_key_version, b.guest_id, b.room_type, b.check_in, b.check_out, "
                    + "b.room_count, b.source, b.special_requests, b.total, b.status, b.created_at";

    private Booking mapBooking(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Booking booking = new Booking();
        booking.setBookingId(rs.getInt("booking_id"));
        booking.setBookingNumber(this.numbers.read(rs, booking.getBookingId()));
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
    }

    private final JdbcTemplate jdbc;
    private final BookingNumberProtection numbers;

    public BookingRepository(JdbcTemplate jdbc, BookingNumberProtection numbers) {
        this.jdbc = jdbc;
        this.numbers = numbers;
    }

    /**
     * 插入订单，主键由数据库 AUTO_INCREMENT 生成后回写到对象，并返回该 id。
     * 调用方用返回的 id / booking.getBookingId() 继续写 booking_night。
     */
    @Transactional
    public int insertBooking(Booking booking) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO booking (guest_id, room_type, check_in, check_out, "
                            + "room_count, source, special_requests, total, status, created_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, booking.getGuestId());
            ps.setString(2, booking.getRoomType());
            ps.setDate(3, Date.valueOf(booking.getCheckIn()));
            ps.setDate(4, Date.valueOf(booking.getCheckOut()));
            ps.setInt(5, booking.getRoomCount());
            ps.setString(6, booking.getSource());
            ps.setString(7, booking.getSpecialRequests());
            ps.setInt(8, booking.getTotal());
            ps.setString(9, booking.getStatus().name());
            ps.setTimestamp(10, Timestamp.valueOf(booking.getCreatedAt()));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("插入 booking 后未取回自增主键");
        }
        booking.setBookingId(key.intValue());
        storeNumber(booking.getBookingId(), booking.getBookingNumber());
        return booking.getBookingId();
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

    public record RoomLine(String roomType, int roomCount, int total) {}

    public void insertRoomLines(int bookingId, List<RoomLine> lines) {
        jdbc.batchUpdate("INSERT INTO booking_room_type (booking_id, room_type, room_count, line_total) VALUES (?, ?, ?, ?)",
                lines, lines.size(), (ps, line) -> {
                    ps.setInt(1, bookingId);
                    ps.setString(2, line.roomType());
                    ps.setInt(3, line.roomCount());
                    ps.setInt(4, line.total());
                });
    }

    public List<RoomLine> findRoomLines(int bookingId) {
        return jdbc.query("SELECT room_type, room_count, line_total FROM booking_room_type WHERE booking_id = ? ORDER BY room_type",
                (row, index) -> new RoomLine(row.getString(1), row.getInt(2), row.getInt(3)), bookingId);
    }

    public void assignAccount(int bookingId, int accountId) {
        jdbc.update("INSERT INTO account_booking (booking_id, account_id) VALUES (?, ?)", bookingId, accountId);
    }

    public List<Booking> findByAccount(int accountId) {
        return jdbc.query("SELECT " + QUALIFIED_COLUMNS
                        + " FROM booking b JOIN account_booking a ON a.booking_id = b.booking_id"
                        + " WHERE a.account_id = ? ORDER BY b.created_at DESC, b.booking_id DESC",
                this::mapBooking, accountId);
    }

    public boolean isOwnedBy(int bookingId, int accountId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM account_booking WHERE booking_id = ? AND account_id = ?",
                Integer.class, bookingId, accountId);
        return count != null && count == 1;
    }

    public Optional<Booking> findByNumber(String bookingNumber) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking WHERE booking_number_lookup = ?", this::mapBooking, numbers.lookup(bookingNumber))
                .stream().findFirst();
    }

    public Optional<Booking> findByNumberForUpdate(String bookingNumber) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking WHERE booking_number_lookup = ? FOR UPDATE",
                        this::mapBooking, numbers.lookup(bookingNumber))
                .stream().findFirst();
    }

    /** 按主键查；AmountDue 的按 bookingID 查总价走这条（契约 §1.5 第 3 条：金额只存 booking.total）。 */
    public Optional<Booking> findById(int bookingId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking WHERE booking_id = ?", this::mapBooking, bookingId)
                .stream().findFirst();
    }

    /** 该订单已占用的房间（去重、room_id 升序）：延住时按同一批房间申请新增房晚（契约 §1.5 第 7 条）。 */
    public List<Integer> findDistinctRoomIds(int bookingId) {
        return jdbc.queryForList("SELECT DISTINCT room_id FROM booking_night WHERE booking_id = ? ORDER BY room_id",
                Integer.class, bookingId);
    }

    @Transactional
    public long nextSequence(LocalDate day) {
        Date date = Date.valueOf(day);
        jdbc.update("INSERT INTO booking_sequence (booking_date, last_sequence) VALUES (?, 1) "
                + "ON DUPLICATE KEY UPDATE last_sequence = last_sequence + 1", date);
        return jdbc.queryForObject("SELECT last_sequence FROM booking_sequence WHERE booking_date = ?", Long.class, date);
    }

    public void storeNumber(int id, String number) {
        jdbc.update("UPDATE booking SET booking_number_encrypted = ?, booking_number_lookup = ?, pii_key_version = ? WHERE booking_id = ?",
                numbers.encrypt(id, number), numbers.lookup(number), BookingNumberProtection.KEY_VERSION, id);
    }

    /** 订单号与证件号必须同时对上（契约 §1.5/C-10）：任一不符都返回空，不区分哪项错。 */
    public Optional<Booking> findByNumberAndIdentity(String bookingNumber, String identityNumber) {
        return jdbc.query("SELECT " + QUALIFIED_COLUMNS
                        + " FROM booking b JOIN guest g ON g.guest_id = b.guest_id "
                        + "WHERE b.booking_number_lookup = ? AND g.identity_number = ?",
                this::mapBooking, numbers.lookup(bookingNumber), identityNumber)
                .stream().findFirst();
    }


    public List<Booking> list() {
        return jdbc.query("SELECT " + COLUMNS + " FROM booking ORDER BY created_at DESC, booking_id DESC", this::mapBooking);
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
                this::mapBooking, Timestamp.valueOf(before));
    }
}
