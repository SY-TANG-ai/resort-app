package com.resort.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ⚠ 越界补齐（非本人职责）：本文件按契约 §3 属 Management 域（`admin` 包，写 RoomService 的人）。
 * 成员 2 在开发阶段 B 的 C-09 下单需要「按房型取可订房间 + 取逐晚价格」，故只补这两个只读查询。
 * 搜房口径 `available`（COUNT(DISTINCT room_id)）与房态写入仍由 Management 域同学实现，本类不改口径。
 * 此越界不记入开发日志。
 */
@Repository
public class RoomRepository {

    private final JdbcTemplate jdbc;

    public RoomRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 该房型在 [checkIn, checkOut) 内**每一晚**都可订的房间，按 room_id 从小到大（契约 §1.5 第 7 条，
     * 保证测试结果确定）。口径：每一晚在 room_availability 都有 status='AVAILABLE' 的行，
     * 且这些日期上 booking_night 里没有该房间的行（「被订走」只记在 booking_night）。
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
    public List<Integer> findNightlyPrices(String roomType, LocalDate checkIn, LocalDate checkOut) {
        List<Integer> prices = new ArrayList<>();
        for (LocalDate night : nightsOf(checkIn, checkOut)) {
            List<Integer> found = jdbc.query("SELECT ra.price FROM room_availability ra "
                            + "JOIN room r ON r.room_id = ra.room_id "
                            + "WHERE r.room_type = ? AND ra.stay_date = ? ORDER BY ra.room_id",
                    (rs, rowNum) -> rs.getInt(1), roomType, Date.valueOf(night));
            if (found.isEmpty()) {
                return Collections.emptyList();
            }
            prices.add(found.get(0));
        }
        return prices;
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

    /** [checkIn, checkOut) 的每一晚；checkOut 当天不算（退房日不占房晚）。 */
    private static List<LocalDate> nightsOf(LocalDate checkIn, LocalDate checkOut) {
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
