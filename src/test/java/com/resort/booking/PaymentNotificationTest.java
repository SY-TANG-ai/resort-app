package com.resort.booking;

import com.resort.adapter.PaymentGateway;
import com.resort.shared.Booking;
import com.resort.shared.BookingRepository;
import com.resort.shared.BookingStatus;
import com.resort.shared.PaymentRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 测试阶段 4：外部隔离与回调（指南 §6 阶段 4、契约 §6.2 第 3 条）。
 *
 * 用真实 HTTP（RANDOM_PORT）打 notify 端点，才能连同 @RequestParam 表单解析、produces=text/plain
 * 一起验证——这两点正是「回调」与其它端点的差别所在。
 *
 * 三条口径：
 *  1) 先错签名再对签名（指南原文）：错签名必须 reject 且**一次都不查网关**；对签名必须查网关。
 *  2) 方案 B（契约 §6.2 第 3 条）：验签通过 + 网关主动查询确认已付之后，回调才写 is_processed；
 *     验签失败绝不写。写入 is_processed 的合法点因此有两个，都以「网关确认已付」为准。
 *  3) 验签是唯一安全门：缺失 / 伪造 / 非数字 out_trade_no 一律 failure，让支付宝按自己的策略重试。
 *
 * PaymentGateway 用 @SpyBean：桩的真实验签判定照跑（sign=SIGN_OK 才对），同时能用 Mockito 验证
 * 「网关到底有没有被查」——@MockBean 会把验签判定也一起替掉，反而测不到桩口径。
 *
 * 这个类用真实 HTTP，请求在别的线程/连接上执行，@Transactional 回滚不了，所以自己建数据、自己清。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PaymentNotificationTest {

    private static final int GUEST_ID = 9101;
    private static final String BOOKING_NO = "R-NOTIFY-01";
    private static final LocalDate N1 = LocalDate.of(2026, 12, 1);
    private static final LocalDate N2 = LocalDate.of(2026, 12, 2);

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private BookingRepository bookingRepository;

    @SpyBean
    private PaymentRepository paymentRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @SpyBean
    private PaymentGateway paymentGateway;

    /** 自增主键后 pending 付款的 id 不再可预知，用插入返回值记下来供各用例引用。 */
    private int paymentId;

    @BeforeEach
    void givenPendingBookingPayment() {
        cleanDatabase();
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                GUEST_ID, "回调测试客", "ID-NOTIFY-01", "13900000000", "notify@example.com");
        Booking booking = new Booking(0, BOOKING_NO, GUEST_ID, "Deluxe", N1, N2,
                1, "WEB", "", 800, BookingStatus.RESERVED, LocalDateTime.of(2026, 12, 1, 10, 0));
        bookingRepository.insertBooking(booking);
        paymentId = paymentRepository.insertPendingBookingPayment(booking.getBookingId(), 800, "Alipay");
    }

    @AfterEach
    void cleanDatabase() {
        for (String table : List.of("reminder", "refund", "payment", "booking_night", "booking",
                "member", "guest", "room_availability", "room")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    // ------------------------------------------------------------------ 先错签名

    @Test
    @DisplayName("阶段 4 第 1 条：错签名直接 failure，且一次都不查网关")
    void wrongSignatureIsRejectedAndNeverQueriesGateway() {
        ResponseEntity<String> res = notify(Map.of(
                "out_trade_no", String.valueOf(paymentId), "trade_status", "TRADE_SUCCESS", "sign", "BAD_SIGN"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals("failure", res.getBody());
        verify(paymentGateway, never()).query(anyInt());
        assertFalse(processed(), "验签失败不能碰付款记录");
    }

    @Test
    @DisplayName("阶段 4 第 1 条：缺 sign 同样 failure、不查网关（验签是唯一安全门）")
    void missingSignatureIsRejected() {
        ResponseEntity<String> res = notify(Map.of("out_trade_no", String.valueOf(paymentId)));

        assertEquals("failure", res.getBody());
        verify(paymentGateway, never()).query(anyInt());
        assertFalse(processed());
    }

    // ------------------------------------------------------------------ 再对签名

    @Test
    @DisplayName("阶段 4 第 1 条：对签名必须触发一次主动查询，且响应是纯文本 success")
    void validSignatureTriggersQueryAndReturnsPlainText() {
        ResponseEntity<String> res = notify(Map.of(
                "out_trade_no", String.valueOf(paymentId), "trade_status", "TRADE_SUCCESS", "sign", "SIGN_OK"));

        assertEquals(200, res.getStatusCode().value());
        assertEquals("success", res.getBody());
        assertNotNull(res.getHeaders().getContentType());
        assertTrue(res.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_PLAIN),
                "支付宝只认纯文本，回 JSON 会被判失败并无限重试，实际返回：" + res.getHeaders().getContentType());
        assertFalse(res.getBody().contains("{"), "不能退化成 envelope");
        verify(paymentGateway).query(paymentId);
    }

    @Test
    @DisplayName("阶段 4 第 2 条：方案 B —— 验签失败绝不写，验签 + 网关确认已付才写 is_processed")
    void callbackWritesProcessedOnlyWhenGatewayConfirmsPaid() {
        notify(Map.of("out_trade_no", String.valueOf(paymentId), "sign", "BAD_SIGN"));
        assertFalse(processed(), "验签失败绝不能写 is_processed");

        notify(Map.of("out_trade_no", String.valueOf(paymentId), "sign", "SIGN_OK"));
        assertTrue(processed(), "验签 + 网关主动查询确认已付之后，回调才写 is_processed");
    }

    // ------------------------------------------------------------------ out_trade_no 不可用

    @Test
    @DisplayName("阶段 4：验签通过但 out_trade_no 不合法时 failure，让支付宝重试而不是假装收下")
    void unusableOutTradeNoReturnsFailure() {
        assertEquals("failure", notify(Map.of("out_trade_no", "999999", "sign", "SIGN_OK")).getBody());
        assertEquals("failure", notify(Map.of("out_trade_no", "R-NOTIFY-01", "sign", "SIGN_OK")).getBody());
        assertEquals("failure", notify(Map.of("sign", "SIGN_OK")).getBody());
        assertFalse(processed());
    }

    // ------------------------------------------------------------------ TC-ADD-01 重复回调幂等

    @Test
    @DisplayName("TC-ADD-01：同一回调连提两次幂等 —— 都成功、只写一次 is_processed、不产生额外付款/退款行")
    void duplicateCallbackIsIdempotent() {
        Map<String, String> callback = Map.of(
                "out_trade_no", String.valueOf(paymentId), "trade_status", "TRADE_SUCCESS", "sign", "SIGN_OK");

        // 支付宝重试机制会把同一通知重复投递；两次都必须回 success，否则它会一直重试。
        assertEquals("success", notify(callback).getBody());
        assertEquals("success", notify(callback).getBody());

        assertTrue(processed(), "两次回调后付款仍为已付");
        verify(paymentRepository, times(1)).markProcessed(paymentId);   // 第二次被幂等检查跳过，不重复写
        assertEquals(1, countRows("payment"), "重复回调不得新增付款行");
        assertEquals(0, countRows("refund"), "重复回调不得产生退款行");
    }

    // ------------------------------------------------------------------ 工具

    /** 支付宝回调是 form-urlencoded POST，这里按同样方式发，才能一起验证表单解析。 */
    private ResponseEntity<String> notify(Map<String, String> params) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        new LinkedHashMap<>(params).forEach(form::add);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        return rest.postForEntity("/api/payments/alipay/notify", new HttpEntity<>(form, headers), String.class);
    }

    private boolean processed() {
        return paymentRepository.findById(paymentId).orElseThrow().processed();
    }

    private int countRows(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}
