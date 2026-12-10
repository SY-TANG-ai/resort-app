package com.resort.admin;

import com.resort.shared.Room;
import com.resort.shared.BookingNumberProtection;
import com.resort.shared.RoomAvailability;
import com.resort.shared.RoomAvailabilityStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * room / room_availability 的全部 SQL（Owner：成员 3）。
 *
 * 口径（契约 §1.5）：
 *  - 一间房某晚「可售」= room_availability 有这一晚且 status='AVAILABLE'，并且 booking_night 没有该房该晚的行。
 *    BLOCKED 和已被订走都不可售；没有房态行的日期也不可售（管理员没开放）。
 *  - 房间按 room_id 从小到大分配，保证结果确定。
 *
 * findAvailableRoomIds / findNightlyPrices / isRoomAvailableForNight 三个方法由成员 2 在开发阶段 B 先行补上
 * （下单、延住要用），签名和口径保持不变，BookingService 直接调用它们。
 */
@Repository
public class RoomRepository {

    /** 会和房态变更冲突的订单状态：还会住进来的订单。CHECKED_OUT / CANCELLED 不算冲突。 */
    private static final String ACTIVE_BOOKING_STATUSES = "'RESERVED', 'CHECKED_IN'";

    private static final RowMapper<Room> ROOM_MAPPER = (rs, rowNum) -> new Room(
            rs.getInt("room_id"), rs.getString("room_number"), rs.getString("room_type"),
            rs.getInt("capacity"), rs.getInt("standard_price"));

    private static final RowMapper<RoomAvailability> AVAILABILITY_MAPPER = (rs, rowNum) -> new RoomAvailability(
            rs.getInt("room_id"), rs.getDate("stay_date").toLocalDate(),
            RoomAvailabilityStatus.valueOf(rs.getString("status")), rs.getInt("price"));

    /** 搜房结果的一行：某房型在整个住宿期内可售的间数，以及逐晚标准价。 */
    public record RoomOffer(String roomType, int available, List<Integer> nightlyPrices) {
    }

    /** 和某房某天房态变更冲突的订单，以及要通知的客人（FR-07 / FR-19）。 */
    public record Conflict(String bookingNumber, String guestName, String guestEmail,
                           LocalDate checkIn, LocalDate checkOut) {
    }

    private final JdbcTemplate jdbc;
    private final BookingNumberProtection numbers;

    public RoomRepository(JdbcTemplate jdbc, BookingNumberProtection numbers) {
        this.jdbc = jdbc;
        this.numbers = numbers;
    }

    // ------------------------------------------------------------------ 房间

    public List<Room> listRooms() {
        return jdbc.query("SELECT room_id, room_number, room_type, capacity, standard_price FROM room ORDER BY room_id",
                ROOM_MAPPER);
    }

    public Optional<Room> findRoom(int roomId) {
        return jdbc.query("SELECT room_id, room_number, room_type, capacity, standard_price FROM room WHERE room_id = ?",
                ROOM_MAPPER, roomId).stream().findFirst();
    }

    /** 所有房型，按名字排序（搜房结果顺序固定）。 */
    public List<String> listRoomTypes() {
        return jdbc.queryForList("SELECT DISTINCT room_type FROM room ORDER BY room_type", String.class);
    }

    // ------------------------------------------------------------------ 搜房（FR-01）

    /**
     * 每个房型在 [checkIn, checkOut) 内每一晚都可售的间数和逐晚标准价。
     * 某房型一间都没有、或某晚没有价格的，不出现在结果里。
     */
    public List<RoomOffer> searchOffers(LocalDate checkIn, LocalDate checkOut) {
        List<RoomOffer> offers = new ArrayList<>();
        for (String roomType : listRoomTypes()) {
            int available = findAvailableRoomIds(roomType, checkIn, checkOut).size();
            if (available == 0) {
                continue;
            }
            List<Integer> prices = findNightlyPrices(roomType, checkIn, checkOut);
            if (prices.isEmpty()) {
                continue;
            }
            offers.add(new RoomOffer(roomType, available, prices));
        }
        return offers;
    }

    /**
     * 该房型在 [checkIn, checkOut) 内**每一晚**都可订的房间，按 room_id 从小到大（契约 §1.5 第 7 条）。
     * 口径：每一晚在 room_availability 都有 status='AVAILABLE' 的行，且这些日期上 booking_night 里没有该房间的行。
     * （DS 里写作 lockAvailableRoomIds；真正防并发的是 booking_night 唯一键，这里只是选房。）
     */
    public List<Integer> findAvailableRoomIds(String roomType, LocalDate checkIn, LocalDate checkOut) {
        List<LocalDate> nights = nightsOf(checkIn, checkOut);
        if (nights.isEmpty()) {
            return Collections.emptyList();
        }
        String marks = String.join(", ", Collections.nCopies(nights.size(), "?"));
        List<Object> params = new ArrayList<>();
        params.add(roomType);
        params.addAll(nights);              // COUNT 子查询的 IN
        params.add(nights.size());          // 可订行数必须等于晚数
        params.addAll(nights);              // NOT EXISTS 的 IN
        return jdbc.queryForList("SELECT r.room_id FROM room r WHERE r.room_type = ? "
                        + "AND (SELECT COUNT(*) FROM room_availability ra WHERE ra.room_id = r.room_id "
                        + "AND ra.status = 'AVAILABLE' AND ra.stay_date IN (" + marks + ")) = ? "
                        + "AND NOT EXISTS (SELECT 1 FROM booking_night bn WHERE bn.room_id = r.room_id "
                        + "AND bn.stay_date IN (" + marks + ")) ORDER BY r.room_id",
                Integer.class, params.toArray());
    }

    /**
     * [checkIn, checkOut) 每晚上的价格，逐晚一条（契约 §1.5 第 2 条：逐晚相加，不是单价 × 晚数）。
     * 每晚取该房型 room_id 最小的一行房态价格；任一晚没有房态行则返回空列表，由 Service 判为不可订。
     */
    public record DailyRate(String roomType, LocalDate date, int price) {}

    public List<DailyRate> listDailyRates(LocalDate from, LocalDate to) {
        return jdbc.query("""
                SELECT choices.room_type, choices.stay_date, COALESCE(rate.price, availability.price) AS price
                FROM (
                    SELECT r.room_type, a.stay_date, MIN(a.room_id) AS room_id
                    FROM room_availability a JOIN room r ON r.room_id = a.room_id
                    WHERE a.status = 'AVAILABLE' AND a.stay_date BETWEEN ? AND ?
                    GROUP BY r.room_type, a.stay_date
                ) choices
                JOIN room_availability availability
                  ON availability.room_id = choices.room_id AND availability.stay_date = choices.stay_date
                LEFT JOIN room_type_daily_rate rate
                  ON rate.room_type = choices.room_type AND rate.stay_date = choices.stay_date
                ORDER BY choices.stay_date
                """, (rs, row) -> new DailyRate(rs.getString(1), rs.getDate(2).toLocalDate(), rs.getInt(3)),
                Date.valueOf(from), Date.valueOf(to));
    }

    public List<Integer> findNightlyPrices(String roomType, LocalDate checkIn, LocalDate checkOut) {
        List<Integer> prices = listDailyRates(checkIn, checkOut.minusDays(1)).stream()
                .filter(rate -> rate.roomType().equalsIgnoreCase(roomType)).map(DailyRate::price).toList();
        return prices.size() == java.time.temporal.ChronoUnit.DAYS.between(checkIn, checkOut) ? prices : List.of();
    }

    public void saveDailyRate(String roomType, LocalDate date, int price) {
        jdbc.update("INSERT INTO room_type_daily_rate (room_type, stay_date, price) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE price = ?", roomType, Date.valueOf(date), price, price);
    }

    /**
     * 某一间房在某一晚是否可订：房态有 AVAILABLE 行且 booking_night 无该房该晚的行。
     * 延住时逐晚逐房做冲突预检（契约 §1.5 第 4 条：占用只看 booking_night）。
     */
    public boolean isRoomAvailableForNight(int roomId, LocalDate night) {
        Integer available = jdbc.queryForObject("SELECT COUNT(*) FROM room_availability "
                + "WHERE room_id = ? AND stay_date = ? AND status = 'AVAILABLE'", Integer.class,
                roomId, Date.valueOf(night));
        Integer occupied = jdbc.queryForObject("SELECT COUNT(*) FROM booking_night "
                + "WHERE room_id = ? AND stay_date = ?", Integer.class, roomId, Date.valueOf(night));
        return available != null && available > 0 && (occupied == null || occupied == 0);
    }

    // ------------------------------------------------------------------ 房态管理（FR-16 / FR-19）

    public Optional<RoomAvailability> findAvailability(int roomId, LocalDate date) {
        return jdbc.query("SELECT room_id, stay_date, status, price FROM room_availability "
                + "WHERE room_id = ? AND stay_date = ?", AVAILABILITY_MAPPER, roomId, Date.valueOf(date))
                .stream().findFirst();
    }

    /** 管理页用：[from, to] 内所有房间的房态，按房间、日期排序。 */
    public List<RoomAvailability> listAvailability(LocalDate from, LocalDate to) {
        return jdbc.query("SELECT room_id, stay_date, status, price FROM room_availability "
                        + "WHERE stay_date >= ? AND stay_date <= ? ORDER BY room_id, stay_date",
                AVAILABILITY_MAPPER, Date.valueOf(from), Date.valueOf(to));
    }

    /** 管理页用：[from, to] 内每间房每晚被哪张订单占用（只算 RESERVED / CHECKED_IN）。 */
    public List<Object[]> listOccupancy(LocalDate from, LocalDate to) {
        return listOccupancy(from, to, from);
    }

    public List<Object[]> listOccupancy(LocalDate from, LocalDate to, LocalDate today) {
        return jdbc.query("SELECT bn.room_id, bn.stay_date, b.booking_id, g.name, b.check_in, b.check_out, b.status, b.booking_number_encrypted, b.pii_key_version FROM booking_night bn "
                        + "JOIN booking b ON b.booking_id = bn.booking_id "
                        + "JOIN guest g ON g.guest_id = b.guest_id "
                        + "WHERE bn.stay_date >= ? AND bn.stay_date <= ? AND (b.status IN (" + ACTIVE_BOOKING_STATUSES + ") "
                        + "OR (b.status = 'CHECKED_OUT' AND bn.stay_date < ?)) ORDER BY bn.room_id, bn.stay_date",
                (rs, rowNum) -> new Object[]{rs.getInt(1), rs.getDate(2).toLocalDate(), numbers.read(rs, rs.getInt(3)), rs.getString(4),
                        rs.getDate(5).toLocalDate(), rs.getDate(6).toLocalDate(), rs.getString(7)},
                Date.valueOf(from), Date.valueOf(to), Date.valueOf(today));
    }

    /**
     * 这间房这一晚已经被哪些还会住进来的订单占用（RESERVED / CHECKED_IN），按订单号排序。
     * 这就是 FR-19 要提醒管理员的「受影响订单」，同时带出 FR-07 要通知的客人。
     */
    public List<Conflict> findConflicts(int roomId, LocalDate date) {
        return jdbc.query("SELECT b.booking_id, g.name, g.email, b.check_in, b.check_out, b.booking_number_encrypted, b.pii_key_version "
                        + "FROM booking_night bn "
                        + "JOIN booking b ON b.booking_id = bn.booking_id "
                        + "JOIN guest g ON g.guest_id = b.guest_id "
                        + "WHERE bn.room_id = ? AND bn.stay_date = ? AND b.status IN (" + ACTIVE_BOOKING_STATUSES + ") "
                        + "ORDER BY b.booking_id",
                (rs, rowNum) -> new Conflict(numbers.read(rs, rs.getInt(1)), rs.getString(2), rs.getString(3),
                        rs.getDate(4).toLocalDate(), rs.getDate(5).toLocalDate()),
                roomId, Date.valueOf(date));
    }

    /**
     * 写入某房某天的房态和价格：有这一天的行就更新，没有就插入。
     * 先 UPDATE 再 INSERT，H2 和 MySQL 写法一致（不依赖 MySQL 专有的 ON DUPLICATE KEY UPDATE）。
     * 调用方（RoomService.updateRoom）在事务里调用。
     */
    public void upsertAvailability(int roomId, LocalDate date, RoomAvailabilityStatus status, int price) {
        int updated = jdbc.update("UPDATE room_availability SET status = ?, price = ? WHERE room_id = ? AND stay_date = ?",
                status.name(), price, roomId, Date.valueOf(date));
        if (updated == 0) {
            jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (?, ?, ?, ?)",
                    roomId, Date.valueOf(date), status.name(), price);
        }
    }

    /** [checkIn, checkOut) 的每一晚；checkOut 当天不算（退房日不占房晚）。 */
    static List<LocalDate> nightsOf(LocalDate checkIn, LocalDate checkOut) {
        List<LocalDate> nights = new ArrayList<>();
        if (checkIn == null || checkOut == null) {
            return nights;
        }
        for (LocalDate day = checkIn; day.isBefore(checkOut); day = day.plusDays(1)) {
            nights.add(day);
        }
        return nights;
    }
}
