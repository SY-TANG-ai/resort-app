package com.resort.adapter;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DirectMailSender 的隔离测试（测试阶段 4，DS-EXT-04、DS-RUN-08）：
 * 不连阿里云，用 JDK 自带的 HttpServer 在本机起一个假接口，分别模拟 2xx、可重试 5xx、永久 4xx 和超时。
 */
@ExtendWith(OutputCaptureExtension.class)
class DirectMailSenderTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T01:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final String SECRET = "test-secret-should-never-be-logged";

    private HttpServer server;
    /** 多线程处理：超时用例里第一个请求还在「睡」，第二个请求也要能被接住。 */
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final AtomicInteger calls = new AtomicInteger();
    private final List<Map<String, String>> requests = Collections.synchronizedList(new ArrayList<>());
    /** 第 n 次请求（从 1 开始）返回什么：状态码；-1 表示睡 2 秒制造超时。 */
    private volatile IntFunction<Integer> behaviour = n -> 200;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            int n = calls.incrementAndGet();
            requests.add(parseForm(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            int status = behaviour.apply(n);
            if (status == -1) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                status = 200;
            }
            String body = status == 200
                    ? "{\"RequestId\":\"req-" + n + "\",\"EnvId\":\"1\"}"
                    : "{\"RequestId\":\"req-" + n + "\",\"Code\":\"" + (status >= 500 ? "InternalError" : "InvalidToAddress") + "\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.setExecutor(pool);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        pool.shutdownNow();
    }

    private DirectMailSender sender(int maxAttempts, int dailyLimit) {
        String endpoint = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        return new DirectMailSender(endpoint, "AKID-TEST", SECRET, "noreply@mail.example.com", "Holiday Resort",
                500, 500, maxAttempts, dailyLimit, 1000, 0, CLOCK);
    }

    @Test
    @DisplayName("2xx → true，只请求一次；参数是 SingleSendMail 格式并带签名")
    void successSendsOnce() {
        assertTrue(sender(2, 200).send("rose@example.com", "[入住提醒] 测试", "正文"));

        assertEquals(1, calls.get());
        Map<String, String> form = requests.get(0);
        assertEquals("SingleSendMail", form.get("Action"));
        assertEquals("rose@example.com", form.get("ToAddress"));
        assertEquals("noreply@mail.example.com", form.get("AccountName"));
        assertEquals("AKID-TEST", form.get("AccessKeyId"));
        assertEquals("2026-11-30T01:00:00Z", form.get("Timestamp"));
        assertNotNull(form.get("Signature"));
        assertFalse(form.containsValue(SECRET), "AccessKey Secret 只用来签名，不能出现在请求里");
    }

    @Test
    @DisplayName("可重试的 5xx → 再试一次，第二次成功返回 true")
    void serverErrorIsRetried() {
        behaviour = n -> n == 1 ? 503 : 200;

        assertTrue(sender(2, 200).send("rose@example.com", "s", "b"));
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("一直 5xx → 试满 max-attempts 次后返回 false，不会无限重试")
    void retriesAreCapped() {
        behaviour = n -> 500;

        assertFalse(sender(3, 200).send("rose@example.com", "s", "b"));
        assertEquals(3, calls.get());
    }

    @Test
    @DisplayName("永久 4xx（地址错误等）→ 不重试，直接 false")
    void clientErrorIsNotRetried() {
        behaviour = n -> 400;

        assertFalse(sender(3, 200).send("rose@example.com", "s", "b"));
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("DS-RUN-08：接口 2 秒不回应 → 500ms 超时算失败（可重试），整个调用不会卡住")
    void timeoutFailsFast() {
        behaviour = n -> -1;

        long start = System.nanoTime();
        assertFalse(sender(2, 200).send("rose@example.com", "s", "b"));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertEquals(2, calls.get(), "超时可以重试一次");
        assertTrue(elapsedMs < 1900, "两次超时加起来应约 1 秒，实际 " + elapsedMs + "ms");
    }

    @Test
    @DisplayName("每日配额用完 → 直接 false，不再请求；失败的信不占配额")
    void dailyQuotaIsEnforced() {
        DirectMailSender mail = sender(1, 2);
        assertTrue(mail.send("a@example.com", "s", "b"));
        assertTrue(mail.send("b@example.com", "s", "b"));
        assertFalse(mail.send("c@example.com", "s", "b"));
        assertEquals(2, calls.get());

        behaviour = n -> 400;
        DirectMailSender other = sender(1, 1);
        assertFalse(other.send("a@example.com", "s", "b"));
        assertEquals(0, other.sentToday(), "没发出去的信不算进配额");
    }

    @Test
    @DisplayName("没配置密钥 / 地址无效 → false，不发请求")
    void notConfiguredOrBadAddress() {
        DirectMailSender unconfigured = new DirectMailSender("http://127.0.0.1:1/", "", "", "", "x",
                100, 100, 2, 200, 1000, 0, CLOCK);
        assertFalse(unconfigured.send("rose@example.com", "s", "b"));
        assertFalse(sender(2, 200).send("not-an-address", "s", "b"));
        assertEquals(0, calls.get());
    }

    @Test
    @DisplayName("DS-EXT-07：日志里没有 Secret、正文和完整收件地址")
    void logsAreSanitised(CapturedOutput output) {
        sender(1, 200).send("rose@example.com", "[入住提醒] 测试", "这是正文-不该出现在日志里");

        assertFalse(output.getOut().contains(SECRET));
        assertFalse(output.getOut().contains("这是正文"));
        assertFalse(output.getOut().contains("rose@example.com"));
        assertTrue(output.getOut().contains("r***@example.com"));
    }

    @Test
    @DisplayName("签名：参数不同签名不同；编码按阿里云规则（空格 %20、* %2A、~ 不编码）")
    void signatureAndEncoding() {
        DirectMailSender mail = sender(1, 200);
        Map<String, String> a = new HashMap<>(Map.of("Action", "SingleSendMail", "ToAddress", "a@example.com"));
        Map<String, String> b = new HashMap<>(Map.of("Action", "SingleSendMail", "ToAddress", "b@example.com"));
        assertNotEquals(mail.sign(a), mail.sign(b));
        assertEquals(mail.sign(a), mail.sign(new HashMap<>(a)), "同样的参数签名相同");

        assertEquals("a%20b%2Ac~d", DirectMailSender.percentEncode("a b*c~d"));
        assertEquals("%E4%BD%A0", DirectMailSender.percentEncode("你"));
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> form = new HashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                form.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return form;
    }
}
