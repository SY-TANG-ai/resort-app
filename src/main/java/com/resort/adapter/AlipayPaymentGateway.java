package com.resort.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.shared.OutTradeNo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 支付宝沙箱 adapter（DS §5.2、开发指南 阶段 C）。只在 `cloud` profile 生效；
 * dev / test 仍用 {@link StubPaymentGateway}。
 *
 * 设计取舍：
 *  1. **不引第三方 SDK**：签名用 JDK 的 SHA256withRSA，HTTP 用 JDK HttpClient，
 *     JSON 用已经在 classpath 里的 Jackson。pom.xml 归成员 2，这样一行都不用动。
 *  2. **超时可配**：connect 超时在建 Client 时设，read 超时逐请求设（DS-RUN-08）；
 *     失败一律抛 IllegalStateException，由上层决定「保持 RESERVED」的语义。
 *  3. **query 是最终依据**：`processed` 只由 trade_status 推导，不采信回调参数。
 *  4. **out_trade_no 就是本站 paymentId**（契约 §4.1 C-21），不另造业务单号。
 *  5. 金额：把领域层的整数「元」格式化成两位小数的元字符串传网关。
 *     注意契约 §1.3 原文写「网关参数用分」，与支付宝实际接口（total_amount 单位是元）不一致，
 *     这里按支付宝文档实现，已记录为待修正项。
 *
 * 尚未接线：Stage 4 拿到沙箱账号后，填 `.env` 的 ALIPAY_APP_ID / ALIPAY_PRIVATE_KEY /
 * ALIPAY_PUBLIC_KEY 即可；真实联调（含 C-21 回调）留待 Stage 4。
 */
@Component
@Profile("cloud")
public class AlipayPaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(AlipayPaymentGateway.class);

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String PRE_CREATE = "alipay.trade.precreate";
    private static final String TRADE_QUERY = "alipay.trade.query";
    private static final String TRADE_REFUND = "alipay.trade.refund";
    private static final String PAGE_PAY = "alipay.trade.page.pay";

    private final String gatewayUrl;
    private final String appId;
    private final String privateKeyText;
    private final String publicKeyText;
    private final String notifyUrl;
    /** out_trade_no 前缀：生产留空，本地/演示用它避免与沙箱历史交易撞号。 */
    private final String outTradePrefix;
    /** 收银方式：qr = 当面付预下单返回二维码（默认）；page = 电脑网站支付返回收银台 URL。 */
    private final String checkoutMode;
    private final int readTimeoutMs;
    private final HttpClient httpClient;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    private volatile PrivateKey privateKey;
    private volatile PublicKey publicKey;

    public AlipayPaymentGateway(
            @Value("${resort.payment.gateway:https://openapi-sandbox.dl.alipaydev.com/gateway.do}") String gatewayUrl,
            @Value("${resort.payment.app-id:}") String appId,
            @Value("${resort.payment.private-key:}") String privateKeyText,
            @Value("${resort.payment.public-key:}") String publicKeyText,
            @Value("${resort.payment.notify-url:}") String notifyUrl,
            @Value("${resort.payment.checkout:qr}") String checkoutMode,
            @Value("${resort.payment.out-trade-prefix:}") String outTradePrefix,
            @Value("${resort.payment.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${resort.payment.read-timeout-ms:5000}") int readTimeoutMs,
            Clock clock) {
        this.gatewayUrl = gatewayUrl;
        this.appId = appId;
        this.privateKeyText = privateKeyText;
        this.publicKeyText = publicKeyText;
        this.notifyUrl = notifyUrl;
        this.checkoutMode = checkoutMode == null ? "qr" : checkoutMode.trim().toLowerCase(java.util.Locale.ROOT);
        this.outTradePrefix = outTradePrefix == null ? "" : outTradePrefix;
        this.readTimeoutMs = readTimeoutMs;
        this.clock = clock;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .build();
    }

    // ------------------------------------------------------------------ PaymentGateway

    /**
     * 创建交易，返回给前端的付款入口；真正是否付款成功只看 query。
     *
     * 两种收银方式由 {@code resort.payment.checkout} 决定：
     * - {@code qr}（默认）：当面付 precreate，返回二维码串，适合手机扫码；
     * - {@code page}：电脑网站支付 page.pay，返回收银台 URL，浏览器里可直接登录沙箱买家账号付款。
     * 沙箱实测 precreate 出的二维码链接会跳转到移动端页面，桌面浏览器打不开，
     * 演示和人工联调应使用 page。
     */
    @Override
    public Object pay(Map<String, Object> request) {
        if (request == null) {
            throw new IllegalStateException("支付请求为空");
        }
        return "page".equals(checkoutMode) ? pagePay(request) : preCreate(request);
    }

    /** `alipay.trade.page.pay`：本地组签名参数并拼成收银台 URL，不产生额外网络请求。 */
    private Map<String, Object> pagePay(Map<String, Object> request) {
        int paymentId = requireInt(request.get("paymentId"), "paymentId");
        String method = String.valueOf(request.get("method"));
        if (!"Alipay".equals(method)) {
            throw new IllegalArgumentException("Payment method must be \"Alipay\"");
        }
        String amountYuan = formatYuan(request.get("amount"));

        Map<String, Object> bizContent = new LinkedHashMap<String, Object>();
        bizContent.put("out_trade_no", OutTradeNo.format(outTradePrefix, paymentId));
        bizContent.put("total_amount", amountYuan);
        bizContent.put("subject", "Holiday Resort " + paymentId);
        bizContent.put("product_code", "FAST_INSTANT_TRADE_PAY");

        Map<String, String> params = baseParams(PAGE_PAY, biz(bizContent));
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (query.length() > 0) {
                query.append('&');
            }
            query.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("paymentId", paymentId);
        result.put("outTradeNo", OutTradeNo.format(outTradePrefix, paymentId));
        result.put("paymentUrl", gatewayUrl + "?" + query);
        result.put("amount", amountYuan);
        result.put("processed", false);
        return result;
    }

    /**
     * 主动查询，**支付状态的最终依据**。不写数据库，只把网关事实返回给 Service，
     * 由 Service 决定是否 markProcessed（契约 §6.2）。
     */
    @Override
    public Object query(int paymentId) {
        Map<String, String> params = baseParams(TRADE_QUERY, biz(Map.of("out_trade_no", OutTradeNo.format(outTradePrefix, paymentId))));
        Map<String, Object> response = post(params, "alipay_trade_query_response");

        String tradeStatus = String.valueOf(response.get("trade_status"));
        boolean paid = "TRADE_SUCCESS".equals(tradeStatus) || "TRADE_FINISHED".equals(tradeStatus);

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("paymentId", paymentId);
        result.put("processed", paid);
        result.put("tradeStatus", tradeStatus);
        result.put("amount", response.get("total_amount"));
        return result;
    }

    /**
     * 异步通知验签：RSA2 验证 + 核对 app_id。
     * 任何异常（密钥缺失、base64 非法）都返回 false，**绝不能把「验签失败」当成通过**。
     */
    @Override
    public boolean verifyNotification(Map<String, String> params) {
        if (params == null || params.isEmpty()) {
            return false;
        }
        try {
            String notifiedAppId = params.get("app_id");
            if (appId != null && !appId.isEmpty() && notifiedAppId != null && !appId.equals(notifiedAppId)) {
                log.warn("alipay notify app_id 不匹配：期望 {}，实际 {}", appId, notifiedAppId);
                return false;
            }
            return AlipaySignature.verifyNotification(params, publicKey());
        } catch (RuntimeException e) {
            log.warn("alipay notify 验签异常，视为不通过：{}", e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------ 具体交易

    /** 创建交易，返回二维码串给前端展示。真正是否付款成功只看 query。 */
    private Map<String, Object> preCreate(Map<String, Object> request) {
        int paymentId = requireInt(request.get("paymentId"), "paymentId");
        String method = String.valueOf(request.get("method"));
        if (!"Alipay".equals(method)) {
            throw new IllegalArgumentException("Payment method must be \"Alipay\"");
        }
        String amountYuan = formatYuan(request.get("amount"));

        Map<String, Object> bizContent = new LinkedHashMap<String, Object>();
        bizContent.put("out_trade_no", OutTradeNo.format(outTradePrefix, paymentId));
        bizContent.put("total_amount", amountYuan);
        bizContent.put("subject", "Holiday Resort 会员/订单 " + paymentId);

        Map<String, Object> response = post(
                baseParams(PRE_CREATE, biz(bizContent)), "alipay_trade_precreate_response");

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("paymentId", paymentId);
        result.put("outTradeNo", OutTradeNo.format(outTradePrefix, paymentId));
        result.put("qrCode", response.get("qr_code"));
        result.put("amount", amountYuan);
        result.put("processed", false);   // 预创建完成不等于已付款
        return result;
    }

    /** `alipay.trade.refund`：按 out_trade_no 全额或部分退款；code≠10000 由 post() 抛异常。 */
    @Override
    public Object refund(int paymentId, int amount) {
        String amountYuan = formatYuan(amount);

        Map<String, Object> bizContent = new LinkedHashMap<String, Object>();
        bizContent.put("out_trade_no", OutTradeNo.format(outTradePrefix, paymentId));
        bizContent.put("refund_amount", amountYuan);

        Map<String, Object> response = post(
                baseParams(TRADE_REFUND, biz(bizContent)), "alipay_trade_refund_response");

        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("paymentId", paymentId);
        result.put("refunded", response.get("fund_change"));
        result.put("amount", amountYuan);
        return result;
    }

    // ------------------------------------------------------------------ 组包 / 传输

    private Map<String, String> baseParams(String method, String bizContent) {
        requireConfigured();
        Map<String, String> params = new LinkedHashMap<String, String>();
        params.put("app_id", appId);
        params.put("method", method);
        params.put("format", "JSON");
        params.put("charset", "utf-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now(clock).format(TIMESTAMP_FORMAT));
        params.put("version", "1.0");
        if (notifyUrl != null && !notifyUrl.isEmpty()) {
            params.put("notify_url", notifyUrl);
        }
        params.put("biz_content", bizContent);
        params.put("sign", AlipaySignature.signRequest(params, privateKey()));
        return params;
    }

    /** 发请求并取出业务子响应；code 不是 10000 一律当失败。 */
    private Map<String, Object> post(Map<String, String> params, String responseKey) {
        String body = transmit(params);
        try {
            JsonNode root = json.readTree(body);
            JsonNode sub = root.get(responseKey);
            if (sub == null) {
                throw new IllegalStateException("支付宝响应缺少 " + responseKey + "：" + shorten(body));
            }
            String code = sub.path("code").asText("");
            if (!"10000".equals(code)) {
                throw new IllegalStateException("支付宝返回失败 code=" + code
                        + " sub_msg=" + sub.path("sub_msg").asText("") + " msg=" + sub.path("msg").asText(""));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> converted = json.convertValue(sub, Map.class);
            return converted;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("支付宝响应解析失败：" + shorten(body), e);
        }
    }

    private String transmit(Map<String, String> params) {
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (form.length() > 0) {
                form.append('&');
            }
            form.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(gatewayUrl))
                .timeout(Duration.ofMillis(readTimeoutMs))
                .header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException("支付宝网关 HTTP " + response.statusCode());
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("调用支付宝网关被中断", e);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            // 含连接超时 / 读超时 / IO 异常：上层据此保持订单 RESERVED
            throw new IllegalStateException("调用支付宝网关失败（超时或网络异常）：" + e, e);
        }
    }

    // ------------------------------------------------------------------ 辅助

    private String biz(Map<String, ?> values) {
        try {
            return json.writeValueAsString(values);
        } catch (Exception e) {
            throw new IllegalStateException("biz_content 序列化失败", e);
        }
    }

    /** 领域层是整数「元」；支付宝 total_amount 要两位小数的元字符串。 */
    static String formatYuan(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("金额为空");
        }
        BigDecimal amount;
        if (value instanceof Number number) {
            amount = BigDecimal.valueOf(number.doubleValue());
        } else {
            try {
                amount = new BigDecimal(String.valueOf(value).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("金额格式不正确：" + value);
            }
        }
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static int requireInt(Object value, String name) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(name + " 必须是整数：" + value);
        }
    }

    private void requireConfigured() {
        if (appId == null || appId.isEmpty() || privateKeyText == null || privateKeyText.isEmpty()) {
            throw new IllegalStateException(
                    "cloud profile 缺少支付宝配置：请设置 ALIPAY_APP_ID / ALIPAY_PRIVATE_KEY / ALIPAY_PUBLIC_KEY");
        }
    }

    private PrivateKey privateKey() {
        PrivateKey cached = privateKey;
        if (cached == null) {
            cached = AlipaySignature.parsePrivateKey(privateKeyText);
            privateKey = cached;
        }
        return cached;
    }

    private PublicKey publicKey() {
        PublicKey cached = publicKey;
        if (cached == null) {
            cached = AlipaySignature.parsePublicKey(publicKeyText);
            publicKey = cached;
        }
        return cached;
    }

    private static String shorten(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= 200 ? body : body.substring(0, 200) + "...";
    }
}
