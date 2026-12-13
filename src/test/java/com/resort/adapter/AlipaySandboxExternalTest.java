package com.resort.adapter;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实支付宝沙箱联调（开发指南 阶段 4 第 4 条，{@code @Tag("external")}）。
 *
 * 只有设置好下面 3 个环境变量才会运行，平时 {@code mvn test} 自动跳过，不产生任何外部请求：
 *   ALIPAY_APP_ID、ALIPAY_PRIVATE_KEY、ALIPAY_PUBLIC_KEY（沙箱应用的 APPID / 应用私钥 / 支付宝公钥）
 *
 * 运行：设置环境变量后 {@code mvn test -Dtest=AlipaySandboxExternalTest}
 *
 * <h2>2026-12-13 实测到的沙箱行为（决定了 pay() 的实现选型）</h2>
 * <ul>
 *   <li>{@code alipay.trade.precreate}：返回 10000 + qr_code，但**在买家扫码付款前，
 *       该订单用 {@code alipay.trade.query} 查不到**（ACQ.TRADE_NOT_EXIST）。
 *       所以「先 precreate 再立刻 query 判断是否已付」在沙箱里无法验证。</li>
 *   <li>{@code alipay.trade.create}：返回 40004 ACQ.INVALID_PARAMETER，当前沙箱应用不可用。</li>
 *   <li>{@code alipay.trade.page.pay}（电脑网站支付）：**可用**，GET 网关直接返回收银台 HTML。</li>
 *   <li>{@code alipay.trade.query}、{@code alipay.trade.refund}：对不存在的交易稳定返回
 *       40004 ACQ.TRADE_NOT_EXIST —— 这恰好证明 APPID/私钥/网关匹配且 RSA2 签名正确。</li>
 * </ul>
 *
 * 注意：**不要把密钥写进本文件或任何被 git 跟踪的文件**；本类只从 System.getenv 读取。
 */
@Tag("external")
@EnabledIfEnvironmentVariable(named = "ALIPAY_APP_ID", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ALIPAY_PRIVATE_KEY", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ALIPAY_PUBLIC_KEY", matches = ".+")
class AlipaySandboxExternalTest {

    /** 沙箱网关固定地址；不要与生产网关 openapi.alipay.com 混用。 */
    private static final String SANDBOX_GATEWAY = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";

    private AlipayPaymentGateway gateway() {
        return new AlipayPaymentGateway(
                SANDBOX_GATEWAY,
                System.getenv("ALIPAY_APP_ID"),
                System.getenv("ALIPAY_PRIVATE_KEY"),
                System.getenv("ALIPAY_PUBLIC_KEY"),
                "",
                "qr",
                "",
                5_000,
                10_000,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    /** 每次运行用不同的 out_trade_no，避免沙箱里「交易已存在」把结果搅浑。 */
    private static int uniqueOrderNo() {
        return (int) (System.currentTimeMillis() % 1_000_000_000L);
    }

    @Test
    @DisplayName("DS-EXT-03：向沙箱下单能拿到二维码（APPID / 私钥 / 网关匹配且签名正确）")
    void preCreateReturnsQrCode() {
        int orderNo = uniqueOrderNo();
        Map<String, Object> receipt = payWithRetry(orderNo);

        assertNotNull(receipt.get("qrCode"), "沙箱未返回 qr_code：" + receipt);
        assertEquals(String.valueOf(orderNo), receipt.get("outTradeNo"));
        assertEquals(false, receipt.get("processed"), "预创建不等于已付款");
        System.out.println("[sandbox] precreate ok, outTradeNo=" + orderNo + " qrCode=" + receipt.get("qrCode"));
    }

    /** 沙箱会间歇性返回 20000，重试两次仍失败就按「外部环境不可用」中止。 */
    private Map<String, Object> payWithRetry(int orderNo) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> receipt = (Map<String, Object>) gateway().pay(
                        Map.of("paymentId", orderNo, "amount", 0.01, "method", "Alipay"));
                return receipt;
            } catch (RuntimeException e) {
                last = e;
                if (!isUnavailable(String.valueOf(e.getMessage()))) {
                    throw e;
                }
                try {
                    Thread.sleep(2_000L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        Assumptions.abort("支付宝沙箱暂时不可用（限流），本次记 BLOCKED：" + last.getMessage());
        throw last;
    }

    /**
     * 沙箱侧"暂时不可用"的几种表现，出现任何一种都说明是外部环境问题、不是我们的代码问题：
     * <ul>
     *   <li>{@code code=20000} + Service Currently Unavailable —— 限流；</li>
     *   <li>{@code HTTP 502/503/504} —— 网关自身超时（2026-12-14 实测 precreate 返回过 504）；</li>
     *   <li>{@code 超时 / timed out} —— 读超时。</li>
     * </ul>
     */
    private static boolean isUnavailable(String message) {
        return message.contains("20000")
                || message.contains("Service Currently Unavailable")
                || message.contains("HTTP 5")
                || message.contains("超时")
                || message.contains("timed out");
    }

    /**
     * 沙箱会间歇性返回 code=20000「Service Currently Unavailable」。
     * 那是外部环境不可用（指南要求记 BLOCKED，不得伪造 PASS），用 assumption 中止；
     * 只有 40004 / ACQ.TRADE_NOT_EXIST 才说明网关验签通过并按业务规则拒绝。
     */
    private static void assertRejectedByGateway(String message) {
        if (isUnavailable(message)) {
            Assumptions.abort("支付宝沙箱暂时不可用（限流），本次记 BLOCKED：" + message);
        }
        assertTrue(message.contains("40004") || message.contains("TRADE_NOT_EXIST"),
                "期望 40004 / ACQ.TRADE_NOT_EXIST，实际：" + message);
    }

    @Test
    @DisplayName("DS-EXT-03：查询不存在的交易返回 40004（说明请求确实到了网关并被验签）")
    void queryUnknownTradeReturnsBusinessError() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> gateway().query(987_654_321));

        assertRejectedByGateway(error.getMessage());
        System.out.println("[sandbox] unknown trade -> " + error.getMessage());
    }

    @Test
    @DisplayName("FR-20 / DS-EXT-03：对不存在的交易退款同样被网关拒绝")
    void refundUnknownTradeIsRejected() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> gateway().refund(987_654_321, 1));

        assertRejectedByGateway(error.getMessage());
        System.out.println("[sandbox] refund unknown trade -> " + error.getMessage());
    }

    @Test
    @DisplayName("DS-EXT-03：沙箱已开通电脑网站支付 page.pay（返回收银台 HTML）")
    void pagePayIsAvailableInSandbox() throws Exception {
        String outTradeNo = String.format("%d", System.nanoTime() % 1_000_000_000L);

        Map<String, String> params = new LinkedHashMap<>();
        params.put("app_id", System.getenv("ALIPAY_APP_ID"));
        params.put("method", "alipay.trade.page.pay");
        params.put("format", "JSON");
        params.put("charset", "utf-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        params.put("version", "1.0");
        params.put("biz_content", "{\"out_trade_no\":\"" + outTradeNo + "\",\"total_amount\":\"0.01\","
                + "\"subject\":\"page-pay probe\",\"product_code\":\"FAST_INSTANT_TRADE_PAY\"}");
        params.put("sign", AlipaySignature.signRequest(params,
                AlipaySignature.parsePrivateKey(System.getenv("ALIPAY_PRIVATE_KEY"))));

        StringBuilder query = new StringBuilder();
        for (var entry : params.entrySet()) {
            if (query.length() > 0) {
                query.append('&');
            }
            query.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                 .append('=').append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(SANDBOX_GATEWAY + "?" + query))
                .timeout(Duration.ofSeconds(15)).GET().build();
        HttpResponse<String> response = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
                .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(200, response.statusCode());
        String body = response.body();
        assertTrue(body.toLowerCase().startsWith("<!doctype html") || body.contains("<html"),
                "期望收银台 HTML，实际返回：" + body.substring(0, Math.min(200, body.length())));
        assertTrue(!body.contains("alipay_trade_page_pay_response"), "page.pay 被拒：" + body);
        System.out.println("[sandbox] page.pay ok, outTradeNo=" + outTradeNo + " bodyLength=" + body.length());
    }
}
