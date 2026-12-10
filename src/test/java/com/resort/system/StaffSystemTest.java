package com.resort.system;

import com.resort.adapter.MailTemplates;
import com.resort.adapter.StubMailSender;
import com.resort.adapter.StubMailSender.SentMail;
import com.resort.adapter.StubPmsInterface;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Staff 系统测试（测试阶段 5，成员 3）：真实启动应用（RANDOM_PORT），只通过 HTTP 操作。
 * 用独立的 staff session，支付 / 邮件 / PMS 都是确定性的 Stub。每个用例自己清空并准备数据，不依赖 seed 和执行顺序。
 *
 * 日期都相对「今天」（Asia/Shanghai）计算，因为改房态不允许改今天以前的日期，写死日期的测试过一段时间就会失效。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StaffSystemTest {
    @Autowired
    private com.resort.shared.BookingNumberProtection bookingNumbers;

    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Shanghai"));
    private static final LocalDate N1 = TODAY.plusDays(20);
    private static final LocalDate N2 = N1.plusDays(1);
    private static final LocalDate N3 = N1.plusDays(2);
    private static final LocalDate N4 = N1.plusDays(3);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StubMailSender mailSender;

    @Autowired
    private StubPmsInterface pms;

    /** room 801 / 802 Deluxe 800 元，N1 ~ N4 四晚全部 AVAILABLE。 */
    @BeforeEach
    void givenTwoDeluxeRooms() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_type_daily_rate", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO room VALUES (801, 'D-801', 'Deluxe', 2, 800)");
        jdbc.update("INSERT INTO room VALUES (802, 'D-802', 'Deluxe', 2, 800)");
        for (LocalDate night : List.of(N1, N2, N3, N4)) {
            jdbc.update("INSERT INTO room_availability VALUES (801, ?, 'AVAILABLE', 800)", Date.valueOf(night));
            jdbc.update("INSERT INTO room_availability VALUES (802, ?, 'AVAILABLE', 800)", Date.valueOf(night));
        }
        mailSender.clearOutbox();
        pms.clear();
    }

    @Test
    @DisplayName("FR-16~20 / DS-UI-02/04：Staff 登录→查预订→改价→冲突二次确认→改状态→延住→退款")
    void staffManagementFlow() {
        // 客人下单并付款（匿名）：Deluxe 两晚，系统按 room_id 从小到大分配 801
        String bookingNo = createPaidBooking("ID-STAFF-01", "guest01@example.com", N1, N3);
        String staff = login("/api/staff/login", Map.of("username", "admin", "password", "Admin@123"));

        // 1. FR-17：订单列表能看到这张单
        List<Map<String, Object>> bookings = listOf(call("GET", "/api/admin/bookings", null, staff));
        assertTrue(bookings.stream().anyMatch(b -> bookingNo.equals(b.get("bookingNo"))));

        // 2. 房态表：801 的 N1 显示被这张单占用
        List<Map<String, Object>> grid = listOf(call("GET", "/api/admin/rooms?from=" + N1 + "&to=" + N4, null, staff));
        assertEquals(8, grid.size(), "2 间房 × 4 天");
        assertTrue(grid.stream().anyMatch(d -> Integer.valueOf(801).equals(d.get("roomId"))
                && N1.toString().equals(d.get("date")) && bookingNo.equals(d.get("bookingNo"))));

        // The new type rate only affects available rooms and future quotes.
        Map<String, Object> priced = dataOf(call("PATCH", "/api/admin/room-rates",
                Map.of("date", N1.toString(), "roomType", "Deluxe", "price", 900), staff));
        assertEquals(1, ((Number) priced.get("available")).intValue());
        assertEquals(800, price(802, N1));
        List<Map<String, Object>> offers = listOf(call("GET",
                "/api/rooms/search?checkIn=" + N1 + "&checkOut=" + N3 + "&roomCount=1", null, null));
        assertEquals(1700, ((Number) offers.get(0).get("price")).intValue());

        // 4. FR-19：把 801 的 N1 改成不可售，第一次只返回受影响订单，数据库不变
        Map<String, Object> first = dataOf(call("PATCH", "/api/rooms/801/availability",
                update(N1, "BLOCKED", 800, false), staff));
        assertEquals(Boolean.FALSE, first.get("applied"));
        assertEquals(List.of(bookingNo), first.get("affectedBookings"));
        assertEquals("AVAILABLE", status(801, N1), "未确认不写库");
        assertTrue(mailSender.outbox().isEmpty(), "未确认不发通知");

        // 5. FR-19 / FR-07：确认后才写库，受影响客人收到一封房态变更通知，并推送 PMS
        Map<String, Object> confirmed = dataOf(call("PATCH", "/api/rooms/801/availability",
                update(N1, "BLOCKED", 800, true), staff));
        assertEquals(Boolean.TRUE, confirmed.get("applied"));
        assertEquals(1, ((Number) confirmed.get("notified")).intValue());
        assertEquals("BLOCKED", status(801, N1));
        List<SentMail> notices = mailSender.outbox();
        assertEquals(1, notices.size());
        assertEquals("guest01@example.com", notices.get(0).to());
        assertTrue(notices.get(0).subject().startsWith(MailTemplates.ROOM_CHANGE_PREFIX));
        assertTrue(pms.records().stream().anyMatch(r -> "ROOM_CHANGE".equals(r.recordType())));

        // 6. FR-18：改住宿状态 RESERVED → CHECKED_IN
        assertEquals("CHECKED_IN", dataOf(call("PATCH", "/api/bookings/" + bookingNo + "/status",
                Map.of("status", "CHECKED_IN"), staff)).get("status"));

        // 7. FR-18：延住一晚（N3 → N4），新增房晚写入，退房日更新
        assertEquals(N4.toString(), dataOf(call("PATCH", "/api/bookings/" + bookingNo + "/extend",
                Map.of("newCheckOut", N4.toString()), staff)).get("checkOut"));
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM booking_night bn JOIN booking b "
                + "ON b.booking_id = bn.booking_id WHERE b.booking_number_lookup = ?", Integer.class, bookingNumbers.lookup(bookingNo)).intValue());

        // 8. FR-20：全额退还实付的 1600；后续退款被拒绝
        Map<String, Object> refund = dataOf(call("POST", "/api/bookings/" + bookingNo + "/refund",
                Map.of("reason", "房间维修"), staff));
        assertEquals(1600, ((Number) refund.get("amount")).intValue());
        List<Map<String, Object>> ledger = listOf(call("GET", "/api/admin/payments", null, staff));
        var payment = ledger.stream().filter(row -> bookingNo.equals(row.get("bookingNo"))).findFirst().orElseThrow();
        assertEquals("BOOKING", payment.get("type"));
        assertEquals(Boolean.TRUE, payment.get("processed"));
        assertEquals(1600, ((Number) payment.get("refundedAmount")).intValue());
        var anonymousLedger = call("GET", "/api/admin/payments", null, null).getBody();
        assertEquals("NOT_STAFF", ((Map<?, ?>) anonymousLedger.get("error")).get("code"));
        Map<String, Object> tooMuch = call("POST", "/api/bookings/" + bookingNo + "/refund",
                Map.of("amount", 900, "reason", "超额"), staff).getBody();
        assertEquals(Boolean.FALSE, tooMuch.get("ok"));
        assertEquals("REFUND_NOT_ALLOWED", ((Map<?, ?>) tooMuch.get("error")).get("code"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM refund", Integer.class).intValue());
    }

    @Test
    @DisplayName("FR-16~20：客人 / 会员身份调用管理端接口一律 NOT_STAFF，数据库不变")
    void nonStaffCannotManage() {
        createPaidBooking("ID-STAFF-02", "guest02@example.com", N1, N2);

        for (Object[] request : new Object[][]{
                {"GET", "/api/admin/bookings", null},
                {"GET", "/api/admin/rooms?from=" + N1 + "&to=" + N2, null},
                {"PATCH", "/api/rooms/801/availability", update(N1, "BLOCKED", 800, true)}}) {
            Map<String, Object> body = call((String) request[0], (String) request[1], request[2], null).getBody();
            assertEquals("NOT_STAFF", ((Map<?, ?>) body.get("error")).get("code"), (String) request[1]);
        }
        assertEquals("AVAILABLE", status(801, N1));
    }

    @Test
    @DisplayName("FR-04 / DS-RUN-05：明天入住的订单收到一封提醒；重复运行不重复发；记录为 SENT")
    void reminderIsSentOnceForTomorrowsCheckIn() {
        seedAvailability(TODAY.plusDays(1), TODAY.plusDays(2));
        String bookingNo = createPaidBooking("ID-REM-01", "guest03@example.com", TODAY.plusDays(1), TODAY.plusDays(2));
        createPaidBooking("ID-REM-02", "guest04@example.com", N1, N2);   // 不是明天，不该提醒

        Map<String, Object> run1 = dataOf(call("POST", "/api/reminders/run", Map.of("date", TODAY.toString()), null));
        Map<String, Object> run2 = dataOf(call("POST", "/api/reminders/run", Map.of("date", TODAY.toString()), null));

        assertEquals(1, ((Number) run1.get("sent")).intValue());
        assertEquals(0, ((Number) run2.get("sent")).intValue());
        assertEquals(1, ((Number) run2.get("skipped")).intValue());
        List<SentMail> sent = mailSender.outbox();
        assertEquals(1, sent.size(), "重复运行不重复发信");
        assertEquals("guest03@example.com", sent.get(0).to());
        assertTrue(sent.get(0).subject().contains(bookingNo));
        assertEquals(List.of("SENT"), jdbc.queryForList("SELECT delivery_status FROM reminder", String.class));
    }

    @Test
    @DisplayName("DS-RUN-05：发送一直失败 → 每轮记一次 FAILED，满 3 次后不再尝试")
    void failedReminderStopsAfterThreeAttempts() {
        seedAvailability(TODAY.plusDays(1), TODAY.plusDays(2));
        createPaidBooking("ID-REM-03", "fail-reminder@example.com", TODAY.plusDays(1), TODAY.plusDays(2));

        for (int round = 1; round <= 4; round++) {
            call("POST", "/api/reminders/run", Map.of("date", TODAY.toString()), null);
        }

        assertEquals(3, mailSender.outbox().size(), "第 4 轮不再调用 MailSender");
        assertEquals(List.of("FAILED", "FAILED", "FAILED"),
                jdbc.queryForList("SELECT delivery_status FROM reminder ORDER BY reminder_id", String.class));
    }

    @Test
    @DisplayName("FR-01 / FR-11：搜房只返回每晚都可售的房型；会员价恒为 90%")
    void searchReflectsBlockedNights() {
        String staff = login("/api/staff/login", Map.of("username", "admin", "password", "Admin@123"));
        call("PATCH", "/api/rooms/801/availability", update(N2, "BLOCKED", 800, false), staff);

        List<Map<String, Object>> offers = listOf(call("GET",
                "/api/rooms/search?checkIn=" + N1 + "&checkOut=" + N3 + "&roomCount=1", null, null));
        assertEquals(1, offers.size());
        assertEquals(1, ((Number) offers.get(0).get("available")).intValue(), "801 在 N2 不可售，只剩 802");
        assertEquals(1600, ((Number) offers.get(0).get("price")).intValue());
        assertEquals(1440, ((Number) offers.get(0).get("memberPrice")).intValue());
        assertEquals(1600, ((Number) offers.get(0).get("appliedPrice")).intValue(), "匿名访客按原价");

        assertTrue(listOf(call("GET", "/api/rooms/search?checkIn=" + N1 + "&checkOut=" + N3 + "&roomCount=2",
                null, null)).isEmpty(), "订 2 间时没有房型满足");
    }

    // ------------------------------------------------------------------ 工具

    private void seedAvailability(LocalDate from, LocalDate toExclusive) {
        for (LocalDate night = from; night.isBefore(toExclusive); night = night.plusDays(1)) {
            jdbc.update("INSERT INTO room_availability VALUES (801, ?, 'AVAILABLE', 800)", Date.valueOf(night));
            jdbc.update("INSERT INTO room_availability VALUES (802, ?, 'AVAILABLE', 800)", Date.valueOf(night));
        }
    }

    @Test
    void rateUpdateAppliesToEveryAvailableRoomAndRejectsPastDates() {
        String staff = login("/api/staff/login", Map.of("username", "admin", "password", "Admin@123"));
        dataOf(call("PATCH", "/api/admin/room-rates", Map.of("date", N1.toString(), "roomType", "Deluxe", "price", 950), staff));
        var rows = listOf(call("GET", "/api/admin/rooms?from=" + N1 + "&to=" + N1, null, staff));
        assertEquals(2, rows.size());
        assertTrue(rows.stream().allMatch(row -> Integer.valueOf(950).equals(row.get("price"))));
        assertEquals(800, price(801, N1));
        assertEquals(800, price(802, N1));
        var past = call("PATCH", "/api/admin/room-rates", Map.of("date", TODAY.minusDays(1).toString(),
                "roomType", "Deluxe", "price", 900), staff);
        assertEquals(Boolean.FALSE, past.getBody().get("ok"));
    }

    /** 客人下单（Deluxe 1 间）并用支付宝付清，返回订单号。 */
    private String createPaidBooking(String identity, String email, LocalDate checkIn, LocalDate checkOut) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "系统测试客");
        body.put("identityNumber", identity);
        body.put("phone", "13900000000");
        body.put("email", email);
        body.put("roomType", "Deluxe");
        body.put("checkIn", checkIn.toString());
        body.put("checkOut", checkOut.toString());
        body.put("roomCount", 1);
        jdbc.update("INSERT INTO account (email,password_hash,verified) VALUES (?,?,TRUE)", email,
                "$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry");
        String guest = login("/api/account/login", Map.of("email", email, "password", "Member@123"));
        Map<String, Object> created = dataOf(call("POST", "/api/bookings", body, guest));
        String bookingNo = String.valueOf(created.get("bookingNo"));
        dataOf(call("POST", "/api/payments", Map.of("bookingNo", bookingNo, "method", "Alipay",
                "amount", created.get("total")), guest));
        return bookingNo;
    }

    private static Map<String, Object> update(LocalDate date, String status, int price, boolean confirmed) {
        return Map.of("date", date.toString(), "status", status, "price", price, "confirmed", confirmed);
    }

    private String status(int roomId, LocalDate date) {
        return jdbc.queryForObject("SELECT status FROM room_availability WHERE room_id = ? AND stay_date = ?",
                String.class, roomId, Date.valueOf(date));
    }

    private int price(int roomId, LocalDate date) {
        return jdbc.queryForObject("SELECT price FROM room_availability WHERE room_id = ? AND stay_date = ?",
                Integer.class, roomId, Date.valueOf(date));
    }

    @SuppressWarnings("unchecked")
    private ResponseEntity<Map<String, Object>> call(String method, String url, Object body, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return (ResponseEntity<Map<String, Object>>) (ResponseEntity<?>) rest.exchange(url, HttpMethod.valueOf(method),
                new HttpEntity<>(body, headers), Map.class);
    }

    private String login(String url, Map<String, Object> body) {
        ResponseEntity<Map<String, Object>> res = call("POST", url, body, null);
        assertEquals(Boolean.TRUE, res.getBody().get("ok"), url + " 登录失败：" + res.getBody());
        String setCookie = res.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        return setCookie.split(";")[0];
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ResponseEntity<Map<String, Object>> res) {
        Map<String, Object> body = res.getBody();
        assertEquals(Boolean.TRUE, body.get("ok"), String.valueOf(body));
        assertFalse(body.containsKey("data") && body.get("data") == null, String.valueOf(body));
        return (Map<String, Object>) body.get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(ResponseEntity<Map<String, Object>> res) {
        Map<String, Object> body = res.getBody();
        assertEquals(Boolean.TRUE, body.get("ok"), String.valueOf(body));
        return (List<Map<String, Object>>) body.get("data");
    }
}
