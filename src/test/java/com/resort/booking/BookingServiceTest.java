package com.resort.booking;

import com.resort.booking.BookingDtos.ConfirmPaymentRequest;
import com.resort.booking.BookingDtos.CreateBookingRequest;
import com.resort.shared.ApiException;
import com.resort.shared.BookingStatus;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 测试阶段 3 第 1 条：BookingService 的组件测试。
 * 用**真实 H2 Repository + Stub adapter**（不是 Mockito 假 Repository），覆盖
 * FR-02 下单资料、FR-05 订单查询、FR-06 延住、FR-11 会员价、FR-13 取消、FR-14 会员过期、
 * FR-17 管理端列表、FR-18 状态机以及 C-14/C-16 付款退款。
 *
 * 每个用例在测试事务里跑、结束回滚，所以数据互不污染；需要「整单回滚」这类跨事务断言的场景
 * 放在 booking.BookingRepositoryTest（阶段 2）。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class BookingServiceTest {
    @Autowired
    private com.resort.shared.BookingNumberProtection bookingNumbers;

    private static final LocalDate N1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate N2 = LocalDate.of(2026, 12, 2);
    private static final LocalDate N3 = LocalDate.of(2026, 12, 3);
    private static final Pattern BOOKING_NO = Pattern.compile("^R\\d{8}\\d{3}$");

    @Autowired
    private BookingService bookingService;

    @Autowired
    private JdbcTemplate jdbc;

    // ------------------------------------------------------------------ FR-02 下单

    @Test
    @DisplayName("FR-02：下单写入客人资料、分配房间、返回订单号与总价，状态为 RESERVED")
    void createBookingStoresGuestAndNights() {
        givenSuite(N1, N2, N3);

        Map<String, Object> created = createBooking("张三", "ID-FR02", "Suite", N1, N2, 1);

        String bookingNo = String.valueOf(created.get("bookingNo"));
        assertTrue(BOOKING_NO.matcher(bookingNo).matches(), "订单号格式应为 R+yyyyMMdd+3 位序号，实际 " + bookingNo);
        assertEquals("RESERVED", created.get("status"));
        assertEquals(1200, created.get("total"), "1 晚 Suite 1200，非会员按原价");

        Map<String, Object> fetched = row(bookingService.getBooking(bookingNo, "ID-FR02"));
        assertEquals("Suite", fetched.get("roomType"));
        assertEquals(1200, fetched.get("total"));
        assertTrue(guestExists("ID-FR02"), "FR-02 的客人资料必须落库");
        assertEquals(1, nightsOf(bookingNo), "12-01 入住、12-02 退房只占 1 晚");
        assertQuantity("SELECT COUNT(*) FROM booking_night", 1);
    }

    @Test
    @DisplayName("FR-05：证件号与订单号对不上时按 BOOKING_NOT_FOUND 处理，不泄露是哪一项错")
    void getBookingRejectsMismatchedIdentity() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("李四", "ID-OK", "Suite", N1, N2, 1).get("bookingNo"));

        assertApiError(ErrorCode.BOOKING_NOT_FOUND, () -> bookingService.getBooking(bookingNo, "ID-WRONG"));
        assertApiError(ErrorCode.BOOKING_NOT_FOUND, () -> bookingService.getBooking("R20260101001", "ID-OK"));
    }

    @Test
    @DisplayName("C-09 失败：房态不足时返回 ROOM_UNAVAILABLE，不建单")
    void createBookingFailsWhenNotEnoughRooms() {
        givenSuite(N1, N2, N3);
        givenRoom(4, "Cabin", 300);
        givenAvailability(4, N1, 300);      // 第二间 Cabin 只开 12-01，无法覆盖 12-01~12-02

        assertApiError(ErrorCode.ROOM_UNAVAILABLE,
                () -> bookingService.createBooking(request("王五", "ID-SHORT", "Cabin", N1, N3, 2), null));
    }

    // ------------------------------------------------------------------ FR-11 / FR-14 会员价

    @Test
    @DisplayName("FR-11：有效会员下单按 9 折计价，打折口径来自 PriceCalculator")
    void activeMemberGetsDiscount() {
        givenSuite(N1, N2, N3);
        int memberId = givenGuest("ID-MEMBER");
        givenMember(memberId, "ACTIVE", LocalDate.of(2027, 1, 1));

        Map<String, Object> created = row(bookingService.createBooking(
                request("会员客", "ID-MEMBER", "Suite", N1, N2, 1), memberId));
        assertEquals(1080, created.get("total"), "1200 × 0.9 = 1080");
    }

    @Test
    @DisplayName("FR-14：会员已过期不算会员，仍按原价；会员过期不是错误")
    void expiredMemberPaysFullPrice() {
        givenSuite(N1, N2, N3);
        int memberId = givenGuest("ID-EXPIRED");
        givenMember(memberId, "ACTIVE", LocalDate.of(2025, 1, 1));   // 已过期

        Map<String, Object> created = row(bookingService.createBooking(
                request("过期会员", "ID-EXPIRED", "Suite", N1, N2, 1), memberId));
        assertEquals(1200, created.get("total"), "过期会员按原价");
    }

    // ------------------------------------------------------------------ FR-13 取消

    @Test
    @DisplayName("FR-13：RESERVED 订单可取消并释放房晚，已取消不能再取消")
    void cancelReleasesNightsAndRejectsSecondCancel() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("赵六", "ID-CANCEL", "Suite", N1, N2, 1).get("bookingNo"));
        assertEquals(1, nightsOf(bookingNo));

        Map<String, Object> cancelled = row(bookingService.cancelBooking(bookingNo, "ID-CANCEL"));
        assertEquals("CANCELLED", cancelled.get("status"));
        assertEquals(0, nightsOf(bookingNo), "取消必须释放房晚");

        assertApiError(ErrorCode.BOOKING_NOT_CANCELLABLE,
                () -> bookingService.cancelBooking(bookingNo, "ID-CANCEL"));
    }

    // ------------------------------------------------------------------ FR-18 状态迁移

    @Test
    @DisplayName("FR-18：状态迁移跟随 DS Fig 3，RESERVED 不能直接 CHECKED_OUT")
    void updateStatusFollowsStateMachine() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("钱七", "ID-STATE", "Suite", N1, N2, 1).get("bookingNo"));

        assertApiError(ErrorCode.VALIDATION_ERROR, () -> bookingService.updateStatus(bookingNo, "CHECKED_OUT"));

        Map<String, Object> checkedIn = row(bookingService.updateStatus(bookingNo, "CHECKED_IN"));
        assertEquals("CHECKED_IN", checkedIn.get("status"));

        Map<String, Object> checkedOut = row(bookingService.updateStatus(bookingNo, "CHECKED_OUT"));
        assertEquals("CHECKED_OUT", checkedOut.get("status"));

        assertApiError(ErrorCode.VALIDATION_ERROR, () -> bookingService.updateStatus(bookingNo, "NOT_A_STATUS"));
        assertApiError(ErrorCode.BOOKING_NOT_FOUND, () -> bookingService.updateStatus("R20260101001", "CHECKED_IN"));
    }

    // ------------------------------------------------------------------ FR-06 延住

    @Test
    @DisplayName("FR-06：延住成功时新增房晚并更新退房日期")
    void extendStayAddsNightsAndMovesCheckOut() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("孙八", "ID-EXT", "Suite", N1, N2, 1).get("bookingNo"));

        Map<String, Object> extended = row(bookingService.extendStay(bookingNo, N3));

        assertEquals("2026-12-03", extended.get("checkOut"));
        assertEquals(2, nightsOf(bookingNo), "12-01→12-03 延到 12-03 后占 12-01、12-02 两晚");
        assertEquals("2026-12-03", row(bookingService.getBooking(bookingNo, "ID-EXT")).get("checkOut"));
    }

    @Test
    @DisplayName("FR-06：延住期间房间被占时失败，退房日期保持原值")
    void extendStayConflictKeepsCheckOut() {
        givenSuite(N1, N2, N3);
        String first = String.valueOf(createBooking("周九", "ID-EXT-A", "Suite", N1, N2, 1).get("bookingNo"));
        // 另一单占住 12-02（Suite 只有一间房，必然抢到同一间）
        createBooking("吴十", "ID-EXT-B", "Suite", N2, N3, 1);

        assertApiError(ErrorCode.ROOM_UNAVAILABLE, () -> bookingService.extendStay(first, N3));

        assertEquals("2026-12-02", row(bookingService.getBooking(first, "ID-EXT-A")).get("checkOut"),
                "延住失败后退房日期必须保持原值");
        assertEquals(1, nightsOf(first), "延住失败不能新增房晚");
    }

    @Test
    @DisplayName("FR-06：新退房日期不晚于原退房日期时拒绝延住")
    void extendStayRejectsNonLaterCheckOut() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("郑十一", "ID-EXT-NEG", "Suite", N1, N2, 1).get("bookingNo"));

        assertApiError(ErrorCode.VALIDATION_ERROR, () -> bookingService.extendStay(bookingNo, N2));
    }

    // ------------------------------------------------------------------ FR-17 列表

    @Test
    @DisplayName("FR-17：管理端列表返回订单号、客人、日期、房型、房数、来源、特殊要求、状态与总额")
    void listBookingsReturnsContractFields() {
        givenSuite(N1, N2, N3);
        String bookingNo = String.valueOf(createBooking("冯十二", "ID-LIST", "Suite", N1, N2, 1).get("bookingNo"));

        List<Map<String, Object>> rows = listRows(bookingService.listBookings(new HashMap<>()));

        Map<String, Object> mine = rows.stream()
                .filter(r -> bookingNo.equals(r.get("bookingNo")))
                .findFirst()
                .orElseThrow();
        assertEquals("冯十二", mine.get("guest"));
        assertEquals("ID-LIST", mine.get("identityNumber"));
        assertEquals(N1.toString(), mine.get("checkIn"));
        assertEquals(N2.toString(), mine.get("checkOut"));
        assertEquals("Suite", mine.get("roomType"));
        assertEquals(1, mine.get("roomCount"));
        assertEquals("WEB", mine.get("source"));
        assertEquals("", mine.get("specialRequests"));
        assertEquals("RESERVED", mine.get("status"));
        assertEquals(1200, mine.get("total"));
    }

    // ------------------------------------------------------------------ C-14 / C-16 付款与退款

    @Test
    @DisplayName("C-14：金额与方式都正确时写 pending → 网关 → 置 processed")
    void confirmPaymentWritesProcessedOnce() {
        givenSuite(N1, N2, N3);
        Map<String, Object> created = createBooking("陈十三", "ID-PAY", "Suite", N1, N2, 1);
        String bookingNo = String.valueOf(created.get("bookingNo"));
        int total = (Integer) created.get("total");

        Map<String, Object> paid = row(bookingService.confirmPayment(
                new ConfirmPaymentRequest(bookingNo, "Alipay", (double) total)));

        assertEquals(Boolean.TRUE, paid.get("processed"));
        assertEquals(total, paid.get("amount"));
        int paymentId = (Integer) paid.get("paymentId");
        assertEquals(1, quantity("SELECT COUNT(*) FROM payment WHERE payment_id = ? AND is_processed = 1", paymentId),
                "confirmPayment 确认已付后写 is_processed，且只写一次");
        assertEquals(Boolean.TRUE, row(bookingService.queryPayment(paymentId)).get("processed"),
                "C-15 主动查询应返回已处理");
    }

    @Test
    @DisplayName("C-14 失败：金额不符 → AMOUNT_MISMATCH；非 Alipay → INVALID_PAYMENT_METHOD")
    void confirmPaymentRejectsWrongAmountAndMethod() {
        givenSuite(N1, N2, N3);
        Map<String, Object> created = createBooking("楚十四", "ID-PAY-NEG", "Suite", N1, N2, 1);
        String bookingNo = String.valueOf(created.get("bookingNo"));

        assertApiError(ErrorCode.AMOUNT_MISMATCH, () -> bookingService.confirmPayment(
                new ConfirmPaymentRequest(bookingNo, "Alipay", 9999.0)));
        assertApiError(ErrorCode.INVALID_PAYMENT_METHOD, () -> bookingService.confirmPayment(
                new ConfirmPaymentRequest(bookingNo, "Wechat", 1200.0)));
        assertEquals(0, quantity("SELECT COUNT(*) FROM payment WHERE booking_id = "
                + "(SELECT booking_id FROM booking WHERE booking_number_lookup = ?)", bookingNumbers.lookup(bookingNo)), "校验不过不能写 payment 行");
    }

    @Test
    @DisplayName("C-16：只允许全额退款，未付款和重复退款均拒绝")
    void refundRespectsPaidAmount() {
        givenSuite(N1, N2, N3);
        Map<String, Object> created = createBooking("卫十五", "ID-REFUND", "Suite", N1, N2, 1);
        String bookingNo = String.valueOf(created.get("bookingNo"));
        int total = (Integer) created.get("total");

        assertApiError(ErrorCode.REFUND_NOT_ALLOWED, () -> bookingService.issueRefund(bookingNo, total, "CANCELLED"));

        bookingService.confirmPayment(new ConfirmPaymentRequest(bookingNo, "Alipay", (double) total));
        assertApiError(ErrorCode.REFUND_NOT_ALLOWED, () -> bookingService.issueRefund(bookingNo, 200, "CANCELLED"));
        Map<String, Object> refund = row(bookingService.issueRefund(bookingNo, null, "CANCELLED"));
        assertEquals(total, refund.get("amount"));
        assertEquals("CANCELLED", refund.get("reason"));

        assertApiError(ErrorCode.REFUND_NOT_ALLOWED, () -> bookingService.issueRefund(bookingNo, total, "CANCELLED"),
                "累计退款已用完不能再退");
    }

    // ------------------------------------------------------------------ 工具

    private Map<String, Object> createBooking(String name, String identity, String roomType,
                                             LocalDate checkIn, LocalDate checkOut, int roomCount) {
        return row(bookingService.createBooking(request(name, identity, roomType, checkIn, checkOut, roomCount), null));
    }

    private CreateBookingRequest request(String name, String identity, String roomType,
                                         LocalDate checkIn, LocalDate checkOut, int roomCount) {
        return new CreateBookingRequest(name, identity, "13900000000", identity + "@example.com",
                roomType, checkIn, checkOut, roomCount, "");
    }

    private ApiException assertApiError(ErrorCode expected, Executable call) {
        return assertApiError(expected, call, "期望业务错误 " + expected);
    }

    private ApiException assertApiError(ErrorCode expected, Executable call, String message) {
        ApiException error = assertThrows(ApiException.class, call, message);
        assertEquals(expected, error.getCode(), message);
        return error;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> row(Object data) {
        return (Map<String, Object>) data;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> listRows(Object data) {
        return (List<Map<String, Object>>) data;
    }

    /** Suite 房间（room 3，1200/晚）在给定几晚的房态。 */
    private void givenSuite(LocalDate... nights) {
        givenRoom(3, "Suite", 1200);
        for (LocalDate night : nights) {
            givenAvailability(3, night, 1200);
        }
    }

    private void givenRoom(int roomId, String roomType, int price) {
        jdbc.update("INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES (?, ?, ?, ?, ?)",
                roomId, "R-" + roomId, roomType, 2, price);
    }

    private void givenAvailability(int roomId, LocalDate stayDate, int price) {
        jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (?, ?, 'AVAILABLE', ?)",
                roomId, Date.valueOf(stayDate), price);
    }

    private int givenGuest(String identity) {
        int id = nextId("guest", "guest_id");
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                id, "客人 " + identity, identity, "13900000000", identity + "@example.com");
        return id;
    }

    private void givenMember(int guestId, String status, LocalDate expiry) {
        jdbc.update("INSERT INTO member (guest_id, email, password_hash, failed_logins, membership_status, expiry_date) "
                        + "VALUES (?, ?, 'x', 0, ?, ?)",
                guestId, guestId + "@example.com", status, Date.valueOf(expiry));
    }

    private int nextId(String table, String column) {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(" + column + "), 0) FROM " + table, Integer.class);
        return (max == null ? 0 : max) + 1;
    }

    private boolean guestExists(String identity) {
        return quantity("SELECT COUNT(*) FROM guest WHERE identity_number = ?", identity) == 1;
    }

    private int nightsOf(String bookingNo) {
        return quantity("SELECT COUNT(*) FROM booking_night bn JOIN booking b ON b.booking_id = bn.booking_id "
                + "WHERE b.booking_number_lookup = ?", bookingNumbers.lookup(bookingNo));
    }

    private int quantity(String sql, Object... args) {
        Integer value = jdbc.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private void assertQuantity(String sql, int expected) {
        assertEquals(expected, quantity(sql));
    }
}
