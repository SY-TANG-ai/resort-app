package com.resort.adapter;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 支付宝 adapter 的隔离测试（测试指南 §3 分工表「Alipay adapter」、阶段 4 第 1-2 条）。
 *
 * 用 JDK 自带的 com.sun.net.httpserver 起本地 mock 网关，**不访问真实沙箱**：
 *  - 断言请求参数（method / app_id / sign_type / out_trade_no / total_amount / 签名可验）
 *  - 断言超时被映射成异常（DS-RUN-08）
 *  - 断言验签：正确签名通过、篡改参数与 app_id 不符一律拒绝
 *
 * 真实沙箱（@Tag("external")）留到 Stage 4，届时本类不改，只多一套端到端用例。
 * 覆盖：FR-03、FR-10、FR-20、DS-EXT-03、DS-RUN-08。
 */
class AlipayPaymentGatewayTest {

    private static final String APP_ID = "2021000000000000";
    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private static KeyPair keyPair;

    private HttpServer server;
    private final AtomicReference<String> lastRequestBody = new AtomicReference<String>();
    private final AtomicReference<String> nextResponse = new AtomicReference<String>();
    private volatile long responseDelayMs = 0;

    @BeforeAll
    static void generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keyPair = generator.generateKeyPair();
    }

    @BeforeEach
    void startMockGateway() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/gateway.do", this::handle);
        server.start();
        nextResponse.set(preCreateResponse());
    }

    @AfterEach
    void stopMockGateway() {
        if (server != null) {
            server.stop(0);
        }
    }

    // ------------------------------------------------------------------ 下单

    @Test
    @DisplayName("FR-03 / DS-EXT-03：precreate 请求带齐参数，签名可用公钥验证通过")
    void preCreateSendsSignedRequest() {
        AlipayPaymentGateway gateway = gateway(5000);

        Object result = gateway.pay(Map.of("paymentId", 2, "amount", 100, "method", "Alipay"));

        Map<String, String> params = parseForm(lastRequestBody.get());
        assertEquals("alipay.trade.precreate", params.get("method"));
        assertEquals(APP_ID, params.get("app_id"));
        assertEquals("RSA2", params.get("sign_type"));
        assertEquals("2026-11-29 10:00:00", params.get("timestamp"));
        assertTrue(params.get("biz_content").contains("\"out_trade_no\":\"2\""));
        assertTrue(params.get("biz_content").contains("\"total_amount\":\"100.00\""));
        assertTrue(params.containsKey("sign"), "请求必须带签名");

        // 用同一对密钥验证请求签名
        String content = AlipaySignature.buildSignContent(params, false);
        assertTrue(AlipaySignature.verify(content, params.get("sign"), keyPair.getPublic()),
                "请求签名应可用公钥验证通过");

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result;
        assertEquals("https://qr.alipay.com/mock-precreate", data.get("qrCode"));
        assertEquals(false, data.get("processed"), "预创建完成不等于已付款");
    }

    @Test
    @DisplayName("FR-03：非 Alipay 方式在 adapter 层也被拒（双保险），不发请求")
    void preCreateRejectsNonAlipayMethod() {
        AlipayPaymentGateway gateway = gateway(5000);

        assertThrows(IllegalArgumentException.class,
                () -> gateway.pay(Map.of("paymentId", 2, "amount", 100, "method", "Wechat")));
        assertEquals(null, lastRequestBody.get(), "非法方式不应发出网络请求");
    }

    // ------------------------------------------------------------------ 查询

    @Test
    @DisplayName("FR-10 / DS-RUN-02：trade_status=TRADE_SUCCESS 时 processed=true")
    void queryMarksPaidWhenTradeSuccess() {
        nextResponse.set(queryResponse("TRADE_SUCCESS"));
        AlipayPaymentGateway gateway = gateway(5000);

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) gateway.query(2);

        Map<String, String> params = parseForm(lastRequestBody.get());
        assertEquals("alipay.trade.query", params.get("method"));
        assertTrue(params.get("biz_content").contains("\"out_trade_no\":\"2\""));
        assertEquals(true, data.get("processed"));
        assertEquals("TRADE_SUCCESS", data.get("tradeStatus"));
    }

    @Test
    @DisplayName("FR-10：trade_status=WAIT_BUYER_PAY 时 processed=false（未付款不标记）")
    void queryKeepsUnpaidWhenWaitingForBuyer() {
        nextResponse.set(queryResponse("WAIT_BUYER_PAY"));
        AlipayPaymentGateway gateway = gateway(5000);

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) gateway.query(2);

        assertEquals(false, data.get("processed"));
    }

    // ------------------------------------------------------------------ 退款

    @Test
    @DisplayName("FR-20 / DS-EXT-03：退款走 alipay.trade.refund，带 refund_amount")
    void refundUsesTradeRefund() {
        nextResponse.set("{\"alipay_trade_refund_response\":"
                + "{\"code\":\"10000\",\"msg\":\"Success\",\"fund_change\":\"Y\"}}");
        AlipayPaymentGateway gateway = gateway(5000);

        gateway.refund(2, 50);

        Map<String, String> params = parseForm(lastRequestBody.get());
        assertEquals("alipay.trade.refund", params.get("method"));
        assertTrue(params.get("biz_content").contains("\"out_trade_no\":\"2\""));
        assertTrue(params.get("biz_content").contains("\"refund_amount\":\"50.00\""));
    }

    // ------------------------------------------------------------------ 验签

    @Test
    @DisplayName("DS-RUN-03 / C-21：签名正确的通知验签通过")
    void verifyNotificationAcceptsValidSignature() {
        AlipayPaymentGateway gateway = gateway(5000);

        assertTrue(gateway.verifyNotification(signedNotify()));
    }

    @Test
    @DisplayName("C-21：篡改金额后验签失败")
    void verifyNotificationRejectsTamperedParams() {
        AlipayPaymentGateway gateway = gateway(5000);
        Map<String, String> params = signedNotify();
        params.put("total_amount", "0.01");

        assertFalse(gateway.verifyNotification(params));
    }

    @Test
    @DisplayName("C-21：缺少 sign 一律不通过")
    void verifyNotificationRejectsMissingSign() {
        AlipayPaymentGateway gateway = gateway(5000);
        Map<String, String> params = signedNotify();
        params.remove("sign");

        assertFalse(gateway.verifyNotification(params));
    }

    @Test
    @DisplayName("C-21：app_id 与本站配置不符时拒绝（防串单）")
    void verifyNotificationRejectsForeignAppId() {
        AlipayPaymentGateway gateway = gateway(5000);
        Map<String, String> params = signedNotify();
        params.put("app_id", "9999999999999999");

        assertFalse(gateway.verifyNotification(params));
    }

    @Test
    @DisplayName("C-21：参数为 null 不抛异常，直接返回 false")
    void verifyNotificationHandlesNull() {
        AlipayPaymentGateway gateway = gateway(5000);

        assertFalse(gateway.verifyNotification(null));
        assertFalse(gateway.verifyNotification(Map.of()));
    }

    // ------------------------------------------------------------------ 超时 / 配置

    @Test
    @DisplayName("DS-RUN-08：读超时被映射成 IllegalStateException，上层据此保持未支付")
    void readTimeoutIsReportedAsFailure() {
        responseDelayMs = 800;
        AlipayPaymentGateway gateway = gateway(200);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> gateway.pay(Map.of("paymentId", 2, "amount", 100, "method", "Alipay")));
        assertTrue(e.getMessage().contains("超时") || e.getMessage().contains("失败"),
                "异常信息应能看出是网关调用失败：" + e.getMessage());
    }

    @Test
    @DisplayName("cloud 缺配置时快速失败，并提示要设哪几个环境变量")
    void missingConfigurationFailsFast() {
        AlipayPaymentGateway gateway = new AlipayPaymentGateway(
                baseUrl(), "", "", "", "", "qr", "", 1000, 1000, FIXED_CLOCK);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> gateway.pay(Map.of("paymentId", 2, "amount", 100, "method", "Alipay")));
        assertTrue(e.getMessage().contains("ALIPAY_APP_ID"), e.getMessage());
    }

    @Test
    @DisplayName("金额格式化：整数元 → 两位小数元字符串")
    void formatsAmountAsYuanWithTwoDecimals() {
        assertEquals("100.00", AlipayPaymentGateway.formatYuan(100));
        assertEquals("10.00", AlipayPaymentGateway.formatYuan(10));
        assertEquals("9.90", AlipayPaymentGateway.formatYuan("9.9"));
        assertThrows(IllegalArgumentException.class, () -> AlipayPaymentGateway.formatYuan("abc"));
    }

    // ------------------------------------------------------------------ 辅助

    private AlipayPaymentGateway gateway(int readTimeoutMs) {
        return new AlipayPaymentGateway(
                baseUrl(),
                APP_ID,
                Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()),
                Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded()),
                "",
                "qr",
                "",
                1000,
                readTimeoutMs,
                FIXED_CLOCK);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/gateway.do";
    }

    /** 构造一份签名正确的异步通知参数。 */
    private Map<String, String> signedNotify() {
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("app_id", APP_ID);
        params.put("out_trade_no", "2");
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("total_amount", "100.00");
        params.put("gmt_payment", "2026-11-29 10:05:00");
        params.put("sign_type", "RSA2");
        String content = AlipaySignature.buildSignContent(params, true);
        params.put("sign", AlipaySignature.sign(content, keyPair.getPrivate()));
        return params;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            lastRequestBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        if (responseDelayMs > 0) {
            try {
                Thread.sleep(responseDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] body = nextResponse.get().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json;charset=utf-8");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static Map<String, String> parseForm(String form) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if (form == null || form.isEmpty()) {
            return params;
        }
        for (String pair : form.split("&")) {
            int at = pair.indexOf('=');
            if (at < 0) {
                continue;
            }
            String key = URLDecoder.decode(pair.substring(0, at), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(at + 1), StandardCharsets.UTF_8);
            params.put(key, value);
        }
        return params;
    }

    private static String preCreateResponse() {
        return "{\"alipay_trade_precreate_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                + "\"out_trade_no\":\"2\",\"qr_code\":\"https://qr.alipay.com/mock-precreate\"}}";
    }

    private static String queryResponse(String tradeStatus) {
        return "{\"alipay_trade_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                + "\"out_trade_no\":\"2\",\"trade_status\":\"" + tradeStatus + "\",\"total_amount\":\"100.00\"}}";
    }


    @Test
    @DisplayName("page 收银模式：本地组签名返回收银台 URL，不发网络请求")
    void pageCheckoutReturnsSignedCashierUrl() {
        AlipayPaymentGateway page = new AlipayPaymentGateway(
                baseUrl(), APP_ID,
                Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()),
                Base64.getEncoder().encodeToString(keyPair.getPublic().getEncoded()),
                "", "page", "", 1000, 1000, FIXED_CLOCK);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) page.pay(
                Map.of("paymentId", 7, "amount", 100, "method", "Alipay"));

        String url = String.valueOf(result.get("paymentUrl"));
        assertTrue(url.contains("method=alipay.trade.page.pay"), url);
        assertTrue(url.contains("sign="), url);
        assertEquals(false, result.get("processed"));
    }
}
