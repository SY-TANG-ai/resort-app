package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.shared.Booking;
import com.resort.shared.BookingNight;
import com.resort.shared.BookingRepository;
import com.resort.shared.BookingStatus;
import com.resort.shared.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;

/**
 * 测试阶段 3 第 3 条：15 分钟未付自动取消（DS-RUN-03/04、契约 §6.3 第二个 job）。
 *
 * 三条纪律：
 *  1) 注入**固定 Clock**（Asia/Shanghai），绝不在生产代码里直接 LocalDateTime.now()。
 *  2) 不等待真实 15 分钟：直接调用 expireUnpaidBookings(now) 并显式传 now，构造 14:59 / 15:00 边界。
 *  3) 取消前必须先主动查一次网关（防「14:59 已付款、回调晚到」被误取消），这里用 Mockito 验证这次查询确实发生。
 *
 * 因为要断言「服务动作后的持久化结果」，整个类取消测试事务（NOT_SUPPORTED）让语句自提交，
 * 并在 @BeforeEach 清空 9 张表，避免与 Repository 测试共享 H2 内存库时互相污染。
 */
@JdbcTest
@ActiveProfiles("test")
@Import({BookingRepository.class, PaymentRepository.class})
@Sql(scripts = "classpath:db/schema.sql")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BookingExpiryServiceTest {

    private static final LocalDate N1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate N2 = LocalDate.of(2026, 12, 2);
    /** 下单时间：所有过期判断都以它为基准。 */
    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @MockBean
    private PaymentGateway paymentGateway;

    private BookingExpiryService service;

    @BeforeEach
    void setUp() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
        // 固定时钟：expireUnpaidBookings(now) 显式收 now，时钟只证明「时间来源可注入、时区固定」这一点。
        Clock fixed = Clock.fixed(
                LocalDateTime.of(2026, 12, 1, 10, 15).atZone(ZoneId.of("Asia/Shanghai")).toInstant(),
                ZoneId.of("Asia/Shanghai"));
        service = new BookingExpiryService(bookingRepository, paymentRepository, paymentGateway, fixed);
    }

    // ------------------------------------------------------------------ 边界

    @Test
    @DisplayName("14:59 未到 15 分钟：订单保持 RESERVED，房晚不被释放")
    void notCancelledOneSecondBeforeTimeout() {
        int bookingId = givenReservedBooking(1, "R-EXPIRY-1459");

        int cancelled = service.expireUnpaidBookings(CREATED_AT.plusMinutes(14).plusSeconds(59));

        assertEquals(0, cancelled, "还差 1 秒不能取消");
        assertEquals(BookingStatus.RESERVED, statusOf("R-EXPIRY-1459"));
        assertEquals(1, nightsOf(bookingId), "未取消时房晚必须保留");
    }

    @Test
    @DisplayName("15:00 整：订单转 CANCELLED 并释放房晚")
    void cancelledExactlyAtTimeout() {
        int bookingId = givenReservedBooking(1, "R-EXPIRY-1500");

        int cancelled = service.expireUnpaidBookings(CREATED_AT.plusMinutes(15));

        assertEquals(1, cancelled, "整 15 分钟即过期");
        assertEquals(BookingStatus.CANCELLED, statusOf("R-EXPIRY-1500"));
        assertEquals(0, nightsOf(bookingId), "取消必须释放房晚");
    }

    // ------------------------------------------------------------------ 已付款 / 待付款

    @Test
    @DisplayName("已处理付款的订单永不因超时被取消（无论过了多久）")
    void paidBookingIsNeverCancelled() {
        int bookingId = givenReservedBooking(1, "R-EXPIRY-PAID");
        int paymentId = paymentRepository.nextPaymentId();
        paymentRepository.insertPendingBookingPayment(paymentId, bookingId, 800, "Alipay");
        paymentRepository.markProcessed(paymentId);

        int cancelled = service.expireUnpaidBookings(CREATED_AT.plusHours(1));

        assertEquals(0, cancelled, "有 is_processed=1 的付款就不是未付");
        assertEquals(BookingStatus.RESERVED, statusOf("R-EXPIRY-PAID"));
        assertEquals(1, nightsOf(bookingId));
    }

    @Test
    @DisplayName("取消前先主动查一次网关：pending 付款会被 query，仍未付才取消")
    void pendingPaymentIsQueriedBeforeCancelling() {
        int bookingId = givenReservedBooking(1, "R-EXPIRY-PENDING");
        int paymentId = paymentRepository.nextPaymentId();
        paymentRepository.insertPendingBookingPayment(paymentId, bookingId, 800, "Alipay");

        int cancelled = service.expireUnpaidBookings(CREATED_AT.plusMinutes(15));

        verify(paymentGateway).query(paymentId);
        assertEquals(1, cancelled, "网关查询仍未付，才允许取消");
        assertEquals(BookingStatus.CANCELLED, statusOf("R-EXPIRY-PENDING"));
    }

    // ------------------------------------------------------------------ 工具

    /** 造一单 CREATED_AT 下单的 RESERVED 订单，占住 room 1 的 12-01 一晚。 */
    private int givenReservedBooking(int bookingId, String number) {
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                bookingId, "测试客" + bookingId, "ID-" + bookingId, "13900000000", bookingId + "@example.com");
        jdbc.update("INSERT INTO room (room_id, room_number, room_type, capacity, standard_price) VALUES (?, ?, ?, ?, ?)",
                1, "R-1", "Deluxe", 2, 800);
        jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (?, ?, 'AVAILABLE', ?)",
                1, Date.valueOf(N1), 800);
        bookingRepository.insertBooking(new Booking(bookingId, number, bookingId, "Deluxe", N1, N2, 1, "WEB", "",
                800, BookingStatus.RESERVED, CREATED_AT));
        bookingRepository.insertNights(List.of(new BookingNight(bookingId, 1, N1)));
        return bookingId;
    }

    private BookingStatus statusOf(String bookingNumber) {
        return bookingRepository.findByNumber(bookingNumber).orElseThrow().getStatus();
    }

    private int nightsOf(int bookingId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM booking_night WHERE booking_id = ?",
                Integer.class, bookingId);
        return count == null ? 0 : count;
    }
}
