package com.resort.admin;

import com.resort.admin.RoomRepository.Conflict;
import com.resort.admin.RoomRepository.RoomOffer;
import com.resort.shared.RoomAvailability;
import com.resort.shared.RoomAvailabilityStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RoomRepository 的组件测试（测试阶段 2，@JdbcTest + 真实 H2，每个方法后回滚）。
 * 不依赖 seed：每个用例在 @BeforeEach 自建 3 间房 × 12-01 ~ 12-03 的房态。
 *
 *   room 1 Deluxe 800、room 2 Deluxe 800、room 3 Suite 1200，三天全部 AVAILABLE。
 */
@JdbcTest
@ActiveProfiles("test")
@Import({RoomRepository.class, com.resort.shared.BookingNumberProtection.class})
@Sql(scripts = "classpath:db/schema.sql")
class RoomRepositoryTest {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate D3 = LocalDate.of(2026, 12, 3);
    private static final LocalDate D4 = LocalDate.of(2026, 12, 4);

    @Autowired
    private RoomRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void givenThreeRoomsForThreeNights() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
        room(1, "D-101", "Deluxe", 800);
        room(2, "D-102", "Deluxe", 800);
        room(3, "S-301", "Suite", 1200);
        for (LocalDate d : List.of(D1, D2, D3)) {
            availability(1, d, "AVAILABLE", 800);
            availability(2, d, "AVAILABLE", 800);
            availability(3, d, "AVAILABLE", 1200);
        }
    }

    // ------------------------------------------------------------------ 搜房

    @Test
    @DisplayName("TC-FR-01：住宿期每天都可售 → 按房型汇总间数，房型按名字排序")
    void searchCountsRoomsAvailableEveryNight() {
        List<RoomOffer> offers = repository.searchOffers(D1, D3);

        assertEquals(2, offers.size());
        assertEquals(new RoomOffer("Deluxe", 2, List.of(800, 800)), offers.get(0));
        assertEquals(new RoomOffer("Suite", 1, List.of(1200, 1200)), offers.get(1));
    }

    @ParameterizedTest(name = "room 1 在 {0} 被 {1} → Deluxe 只剩 1 间")
    @CsvSource({"2026-12-01, BLOCKED", "2026-12-02, BLOCKED", "2026-12-01, BOOKED", "2026-12-02, BOOKED"})
    @DisplayName("TC-FR-01：住宿期内任何一晚 BLOCKED 或已被订走，这间房整段都不可售")
    void anyBadNightMakesRoomUnavailable(LocalDate night, String reason) {
        if ("BLOCKED".equals(reason)) {
            jdbc.update("UPDATE room_availability SET status = 'BLOCKED' WHERE room_id = 1 AND stay_date = ?", Date.valueOf(night));
        } else {
            booking(10, "R-10", "RESERVED", D1, D3);
            jdbc.update("INSERT INTO booking_night (booking_id, room_id, stay_date) VALUES (10, 1, ?)", Date.valueOf(night));
        }

        assertEquals(List.of(2), repository.findAvailableRoomIds("Deluxe", D1, D3));
        assertEquals(1, repository.searchOffers(D1, D3).get(0).available());
    }

    @Test
    @DisplayName("TC-FR-01：退房日那晚不占房 —— 12-03 被订走不影响 12-01 ~ 12-03（住 2 晚）")
    void checkoutNightIsNotPartOfTheStay() {
        booking(10, "R-10", "RESERVED", D3, D4);
        jdbc.update("INSERT INTO booking_night (booking_id, room_id, stay_date) VALUES (10, 1, ?)", Date.valueOf(D3));

        assertEquals(List.of(1, 2), repository.findAvailableRoomIds("Deluxe", D1, D3));
    }

    @Test
    @DisplayName("TC-FR-01：某一晚没有房态行（管理员没开放）→ 不可售；三间房都没有这一晚时房型不出现")
    void missingAvailabilityRowIsNotSellable() {
        assertTrue(repository.searchOffers(D3, D4.plusDays(1)).isEmpty(), "12-04 没有任何房态行");
    }

    @Test
    @DisplayName("TC-FR-16：按日期设置的价格覆盖 room.standard_price，逐晚返回")
    void datePriceOverridesBasePrice() {
        jdbc.update("UPDATE room_availability SET price = 1000 WHERE room_id = 1 AND stay_date = ?", Date.valueOf(D2));

        assertEquals(List.of(800, 1000), repository.findNightlyPrices("Deluxe", D1, D3));
    }

    // ------------------------------------------------------------------ 冲突

    @Test
    @DisplayName("TC-FR-19：冲突查询只返回这间房这一晚、且还会住进来（RESERVED / CHECKED_IN）的订单号")
    void conflictsListOnlyActiveBookingsOnThatRoomAndNight() {
        int g = guest(1, "王舒仪", "rose@example.com");
        booking(10, "R-A", "RESERVED", D1, D3);
        booking(11, "R-B", "CHECKED_IN", D1, D3);
        booking(12, "R-C", "CHECKED_OUT", D1, D2);
        jdbc.update("INSERT INTO booking_night VALUES (10, 1, ?)", Date.valueOf(D1));   // 同房同晚 → 冲突
        jdbc.update("INSERT INTO booking_night VALUES (11, 1, ?)", Date.valueOf(D2));   // 同房另一晚 → 不算
        jdbc.update("INSERT INTO booking_night VALUES (12, 2, ?)", Date.valueOf(D1));   // 另一间房 → 不算

        List<Conflict> conflicts = repository.findConflicts(1, D1);

        assertEquals(1, conflicts.size());
        assertEquals("R-A", conflicts.get(0).bookingNumber());
        assertEquals("rose@example.com", conflicts.get(0).guestEmail());
        assertEquals(1, g);
        assertTrue(repository.findConflicts(2, D1).isEmpty(), "CHECKED_OUT 的订单不算冲突");
    }

    // ------------------------------------------------------------------ 写房态

    @Test
    @DisplayName("TC-FR-16：已有这一天 → 更新状态和价格；其他日期、其他房间不受影响")
    void upsertUpdatesOnlyThatRoomAndDate() {
        repository.upsertAvailability(1, D2, RoomAvailabilityStatus.BLOCKED, 950);

        RoomAvailability changed = repository.findAvailability(1, D2).orElseThrow();
        assertEquals(RoomAvailabilityStatus.BLOCKED, changed.getStatus());
        assertEquals(950, changed.getPrice());
        assertEquals(RoomAvailabilityStatus.AVAILABLE, repository.findAvailability(1, D1).orElseThrow().getStatus());
        assertEquals(800, repository.findAvailability(2, D2).orElseThrow().getPrice());
        assertEquals(9, count("room_availability"), "没有多插行");
    }

    @Test
    @DisplayName("TC-FR-16：还没有这一天 → 插入一行（管理员开放新日期）")
    void upsertInsertsNewDate() {
        repository.upsertAvailability(3, D4, RoomAvailabilityStatus.AVAILABLE, 1300);

        assertEquals(1300, repository.findAvailability(3, D4).orElseThrow().getPrice());
        assertEquals(10, count("room_availability"));
    }

    @Test
    @DisplayName("管理页：占用表只列 RESERVED / CHECKED_IN 订单的房晚")
    void occupancyListsActiveBookings() {
        booking(10, "R-A", "RESERVED", D1, D2);
        booking(11, "R-X", "CANCELLED", D2, D3);
        jdbc.update("INSERT INTO booking_night VALUES (10, 1, ?)", Date.valueOf(D1));
        jdbc.update("INSERT INTO booking_night VALUES (11, 2, ?)", Date.valueOf(D2));

        List<Object[]> rows = repository.listOccupancy(D1, D3);

        assertEquals(1, rows.size());
        assertEquals("R-A", rows.get(0)[2]);
        assertEquals(9, repository.listAvailability(D1, D3).size());
    }

    // ------------------------------------------------------------------ 数据准备

    private void room(int id, String number, String type, int price) {
        jdbc.update("INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES (?, ?, ?, 2, ?)",
                id, number, type, price);
    }

    private void availability(int roomId, LocalDate date, String status, int price) {
        jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (?, ?, ?, ?)",
                roomId, Date.valueOf(date), status, price);
    }

    private int guest(int id, String name, String email) {
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, '138', ?)",
                id, name, "ID-" + id, email);
        return id;
    }

    @Autowired
    private com.resort.shared.BookingNumberProtection bookingNumbers;

    private void booking(int id, String number, String status, LocalDate checkIn, LocalDate checkOut) {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM guest WHERE guest_id = 1", Integer.class) == 0) {
            guest(1, "王舒仪", "rose@example.com");
        }
        jdbc.update("INSERT INTO booking (booking_id, booking_number_encrypted, booking_number_lookup, pii_key_version, guest_id, room_type, check_in, check_out, room_count, "
                        + "source, special_requests, total, status, created_at) VALUES (?, ?, ?, ?, 1, 'Deluxe', ?, ?, 1, 'WEB', '', 800, ?, "
                        + "TIMESTAMP '2026-11-20 10:00:00')",
                id, bookingNumbers.encrypt(id, number), bookingNumbers.lookup(number),
                com.resort.shared.BookingNumberProtection.KEY_VERSION, Date.valueOf(checkIn), Date.valueOf(checkOut), status);
    }

    private int count(String table) {
        Map<String, Object> row = jdbc.queryForMap("SELECT COUNT(*) AS c FROM " + table);
        return ((Number) row.get("C")).intValue();
    }
}
