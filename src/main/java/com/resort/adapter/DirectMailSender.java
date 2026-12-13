package com.resort.adapter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 真实发信实现：阿里云 DirectMail「SingleSendMail」接口（Owner：成员 3）。
 *
 * 什么时候启用：配置项 resort.mail.mode = directmail（cloud profile 默认如此；其他 profile 可用环境变量
 * RESORT_MAIL_MODE=directmail 打开，不用切换整套 profile）。
 *
 * 只用 JDK 的 HttpClient 和 HMAC-SHA1，不加 Maven 依赖。请求格式按阿里云 RPC 风格：
 * 公共参数 + 业务参数按名字排序后签名，POST 表单提交到 https://dm.aliyuncs.com/。
 *
 * 四条规则：
 *  1. 超时：连接 connect-timeout-ms，整个请求 read-timeout-ms，超时算失败，不会把调用方卡住。
 *  2. 有限重试：只有「可以重试」的失败（超时、网络错误、HTTP 5xx、限流）才再试，一封信最多 max-attempts 次；
 *     4xx（地址错、签名错、发信地址没验证……）是永久错误，不重试。
 *  3. 配额：每天最多 daily-limit 封、本次运行最多 total-limit 封，超了直接返回 false，不再请求。
 *     （DirectMail 免费额度 200 封/天、2000 封总量；总量计数只在内存，应用重启会清零，所以 total-limit 留了余量。）
 *  4. 不泄露：日志只写打码的收件人、标题、HTTP 状态和错误码，不写正文、AccessKey Secret 和签名。
 *
 * 需要的环境变量：DIRECTMAIL_ACCESS_KEY_ID、DIRECTMAIL_ACCESS_SECRET、DIRECTMAIL_FROM（控制台里验证过的发信地址）。
 * cloud profile 通过 resort.mail.* 读取它们；其他 profile 没有配 resort.mail.* 时直接读这几个环境变量。
 */
@Service
@ConditionalOnProperty(name = "resort.mail.mode", havingValue = "directmail")
public class DirectMailSender implements MailSender {

    private static final Logger log = LoggerFactory.getLogger(DirectMailSender.class);

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'");
    private static final Pattern CODE_PATTERN = Pattern.compile("\"Code\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern REQUEST_ID_PATTERN = Pattern.compile("\"RequestId\"\\s*:\\s*\"([^\"]*)\"");

    /** 一次 HTTP 调用的结果。status = -1 表示没有拿到 HTTP 响应（超时或网络错误）。 */
    record SendResult(int status, String code, String requestId, boolean timeout) {

        boolean accepted() {
            return status >= 200 && status < 300;
        }
    }

    private final String endpoint;
    private final String accessKeyId;
    private final String accessSecret;
    private final String fromAddress;
    private final String fromAlias;
    private final int maxAttempts;
    private final int dailyLimit;
    private final int totalLimit;
    private final long retryBackoffMs;
    private final Duration readTimeout;
    private final HttpClient http;
    private final Clock clock;

    private LocalDate counterDay;
    private int sentToday;
    private int sentTotal;

    public DirectMailSender(
            @Value("${resort.mail.endpoint:https://dm.aliyuncs.com/}") String endpoint,
            @Value("${resort.mail.access-key-id:${DIRECTMAIL_ACCESS_KEY_ID:}}") String accessKeyId,
            @Value("${resort.mail.access-secret:${DIRECTMAIL_ACCESS_SECRET:}}") String accessSecret,
            @Value("${resort.mail.from:${DIRECTMAIL_FROM:}}") String fromAddress,
            @Value("${resort.mail.from-alias:Holiday Resort}") String fromAlias,
            @Value("${resort.mail.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${resort.mail.read-timeout-ms:5000}") int readTimeoutMs,
            @Value("${resort.mail.max-attempts:2}") int maxAttempts,
            @Value("${resort.mail.daily-limit:200}") int dailyLimit,
            @Value("${resort.mail.total-limit:1800}") int totalLimit,
            @Value("${resort.mail.retry-backoff-ms:500}") long retryBackoffMs,
            Clock clock) {
        this.endpoint = endpoint;
        this.accessKeyId = accessKeyId;
        this.accessSecret = accessSecret;
        this.fromAddress = fromAddress;
        this.fromAlias = fromAlias;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.dailyLimit = dailyLimit;
        this.totalLimit = totalLimit;
        this.retryBackoffMs = Math.max(0, retryBackoffMs);
        this.readTimeout = Duration.ofMillis(readTimeoutMs);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(connectTimeoutMs)).build();
        this.clock = clock;
    }

    @Override
    public boolean send(String to, String subject, String body) {
        if (to == null || to.isBlank() || !to.contains("@")) {
            log.warn("mail.directmail result=FAILED reason=INVALID_ADDRESS to={}", StubMailSender.mask(to));
            return false;
        }
        if (accessKeyId.isBlank() || accessSecret.isBlank() || fromAddress.isBlank()) {
            log.error("mail.directmail result=FAILED reason=NOT_CONFIGURED (检查 DIRECTMAIL_* 环境变量)");
            return false;
        }
        if (!reserveQuota()) {
            log.warn("mail.directmail result=FAILED reason=QUOTA_EXCEEDED to={} dailyLimit={} totalLimit={}",
                    StubMailSender.mask(to), dailyLimit, totalLimit);
            return false;
        }
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            SendResult result = sendOnce(to, subject, body);
            log.info("mail.directmail attempt={}/{} to={} subject=\"{}\" status={} code={} requestId={}",
                    attempt, maxAttempts, StubMailSender.mask(to), subject, result.status(),
                    result.code(), result.requestId());
            if (result.accepted()) {
                return true;
            }
            if (!isRetryable(result) || attempt == maxAttempts) {
                break;
            }
            pause();
        }
        releaseQuota();   // 最终没发出去，不占配额
        return false;
    }

    /** 调一次 SingleSendMail，不重试。异常都转成 SendResult，不往外抛。 */
    SendResult sendOnce(String to, String subject, String body) {
        Map<String, String> params = new TreeMap<>();
        params.put("Action", "SingleSendMail");
        params.put("Format", "JSON");
        params.put("Version", "2015-11-23");
        params.put("RegionId", "cn-hangzhou");
        params.put("AccessKeyId", accessKeyId);
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureVersion", "1.0");
        params.put("SignatureNonce", UUID.randomUUID().toString());
        params.put("Timestamp", ZonedDateTime.now(clock.withZone(ZoneOffset.UTC)).format(TIMESTAMP));
        params.put("AccountName", fromAddress);
        params.put("FromAlias", fromAlias);
        params.put("AddressType", "1");
        params.put("ReplyToAddress", "false");
        params.put("ToAddress", to);
        params.put("Subject", subject == null ? "" : subject);
        params.put("TextBody", body == null ? "" : body);
        params.put("Signature", sign(params));

        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(readTimeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formEncode(params)))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String text = response.body() == null ? "" : response.body();
            return new SendResult(response.statusCode(), find(CODE_PATTERN, text), find(REQUEST_ID_PATTERN, text), false);
        } catch (HttpTimeoutException e) {
            return new SendResult(-1, "TIMEOUT", null, true);
        } catch (IOException e) {
            return new SendResult(-1, "IO_ERROR", null, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SendResult(-1, "INTERRUPTED", null, false);
        }
    }

    /** 超时、网络错误、5xx、限流可以重试；其余 4xx 是永久错误。 */
    boolean isRetryable(SendResult result) {
        if (result.accepted()) {
            return false;
        }
        if (result.status() == -1) {
            return !"INTERRUPTED".equals(result.code());
        }
        if (result.status() >= 500 || result.status() == 429) {
            return true;
        }
        return result.code() != null && result.code().startsWith("Throttling");
    }

    // ------------------------------------------------------------------ 配额

    private synchronized boolean reserveQuota() {
        LocalDate today = LocalDate.now(clock);
        if (!today.equals(counterDay)) {
            counterDay = today;
            sentToday = 0;
        }
        if (sentToday >= dailyLimit || sentTotal >= totalLimit) {
            return false;
        }
        sentToday++;
        sentTotal++;
        return true;
    }

    private synchronized void releaseQuota() {
        sentToday = Math.max(0, sentToday - 1);
        sentTotal = Math.max(0, sentTotal - 1);
    }

    synchronized int sentToday() {
        return sentToday;
    }

    // ------------------------------------------------------------------ 签名（阿里云 RPC 签名 v1）

    /** StringToSign = POST&%2F&percentEncode(排序后的参数串)，用 HMAC-SHA1(secret + "&") 签名后 Base64。 */
    String sign(Map<String, String> sortedParams) {
        StringBuilder canonical = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<>(sortedParams).entrySet()) {
            if ("Signature".equals(entry.getKey())) {
                continue;
            }
            if (canonical.length() > 0) {
                canonical.append('&');
            }
            canonical.append(percentEncode(entry.getKey())).append('=').append(percentEncode(entry.getValue()));
        }
        String stringToSign = "POST&" + percentEncode("/") + "&" + percentEncode(canonical.toString());
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec((accessSecret + "&").getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA1 unavailable", e);
        }
    }

    /** 阿里云要求的编码：URL 编码后空格写 %20、* 写 %2A、~ 不编码。 */
    static String percentEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8)
                .replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    }

    private static String formEncode(Map<String, String> params) {
        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (form.length() > 0) {
                form.append('&');
            }
            form.append(percentEncode(entry.getKey())).append('=').append(percentEncode(entry.getValue()));
        }
        return form.toString();
    }

    private static String find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private void pause() {
        if (retryBackoffMs == 0) {
            return;
        }
        try {
            Thread.sleep(retryBackoffMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
