package com.resort.system;

import com.resort.booking.BookingExpiryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpHeaders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Customer 系统测试（开发指南测试阶段 5）：真实 HTTP + H2，跑通客人主链路与 NFR-04，
 * 并给 DS-PERF-01 计时。数据全部由 {@code customer-system-seed.sql} 自建，方法后清理，
 * 不依赖 seed.sql（dev 演示数据）和成员 1/3 的任何结果。
 *
 * 说明：C-07 搜房 / C-08 房态写入已由成员 3 换成真实实现（RoomService + RoomRepository），本类可直接使用；
 * 真实的房态刷新（NFR-05 端到端）与会员价显示（NFR-02）已在对应系统测试中复验。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Sql(scripts = "classpath:sql/customer-system-seed.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class CustomerSystemTest {
    @Autowired
    private com.resort.shared.BookingNumberProtection bookingNumbers;

    // 日期一律相对「今天」：写死具体日期会在那天过去后被「禁止历史日期下单」的规则打回 400，
    // 2026-12-10~13 就是这样让本类在 12-13 之后一直红的。fixture 里用 DATEADD 保持一致。
    private static final String N10 = LocalDate.now().plusDays(1).toString();
    private static final String N11 = LocalDate.now().plusDays(2).toString();
    private static final String N12 = LocalDate.now().plusDays(3).toString();
    private static final String N13 = LocalDate.now().plusDays(4).toString();

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BookingExpiryService expiryService;

    private String guestCookie;

    @BeforeEach
    void signIn() {
        jdbc.update("INSERT INTO account (email,password_hash,verified) VALUES (?,?,TRUE)",
                "customer-system@example.test", "$2a$10$hTXzVnv87v0.YC6TVXG8kuZSQP0QgtFCznSBdg8FZgZ/kSCmwwCry");
        var response = rest.postForEntity("/api/account/login",
                Map.of("email", "customer-system@example.test", "password", "Member@123"), Map.class);
        guestCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0];
    }

    @AfterEach
    void cleanUp() {
        jdbc.execute("DELETE FROM refund");
        jdbc.execute("DELETE FROM payment");
        jdbc.execute("DELETE FROM booking_night");
        jdbc.execute("DELETE FROM reminder");
        jdbc.execute("DELETE FROM booking");
        jdbc.update("DELETE FROM account WHERE email = ?", "customer-system@example.test");
        jdbc.execute("DELETE FROM member");
        jdbc.execute("DELETE FROM guest");
        jdbc.execute("DELETE FROM room_availability");
        jdbc.execute("DELETE FROM room");
    }

    /** FR-01/02/03/05/11/13：搜房 → 创建预订 → 支付 → 查单 → 取消，取消后房晚必须释放。 */
    @Test
    @DisplayName("FR-01~05/11/13：客人主链路（搜房→下单→支付→查单→取消）")
    void guestFlowSearchBookPayQueryCancel() {
        // 1. 搜房：C-07 可达且返回 envelope（房态口径由 Management 域实现，此处只验证链路）
        ResponseEntity<Map> search = get("/api/rooms/search?checkIn=" + N10 + "&checkOut=" + N11 + "&roomCount=1");
        assertEquals(200, search.getStatusCode().value());
        assertEquals(Boolean.TRUE, search.getBody().get("ok"));

        // 2. 下单：Deluxe 一晚 = 800（匿名价）
        Map<String, Object> created = dataOf(post("/api/bookings", booking("ID-SYS-01", "Deluxe", N10, N11)));
        String bookingNo = String.valueOf(created.get("bookingNo"));
        assertEquals("RESERVED", created.get("status"));
        assertEquals(800, ((Number) created.get("total")).intValue());

        // 3. 查单：订单号 + 证件号同时对上才返回
        Map<String, Object> found = dataOf(get("/api/bookings/" + bookingNo));
        assertEquals("RESERVED", found.get("status"));
        assertEquals(800, ((Number) found.get("total")).intValue());

        // 4. 支付：dev/test 走主动查询，结果是 processed
        Map<String, Object> paid = dataOf(post("/api/payments", Map.of(
                "bookingNo", bookingNo, "method", "Alipay", "amount", 800)));
        int paymentId = ((Number) paid.get("paymentId")).intValue();
        assertEquals(Boolean.TRUE, paid.get("processed"));

        // 5. 主动查询：只读，返回同一个 processed
        Map<String, Object> queried = dataOf(get("/api/payments/" + paymentId + "/query"));
        assertEquals(Boolean.TRUE, queried.get("processed"));

        // 6. 取消：RESERVED → CANCELLED，房晚释放
        Map<String, Object> cancelled = dataOf(post("/api/bookings/" + bookingNo + "/cancel",
                Map.of()));
        assertEquals("CANCELLED", cancelled.get("status"));
        assertEquals(0, countNights(bookingNo), "取消后必须删除 booking_night 释放房晚");
    }

    /** NFR-04：两线程同时抢同一房同一晚，数据库唯一键裁决，恰好一单成功且无半成品。 */
    @Test
    @DisplayName("NFR-04：并发订同一房晚只允许一单成功")
    void concurrentSameRoomSameNightOnlyOneBookingSucceeds() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<ResponseEntity<Map>> first = () -> {
                start.await(5, TimeUnit.SECONDS);
                return post("/api/bookings", booking("ID-RACE-A", "Suite", N12, N13));
            };
            Callable<ResponseEntity<Map>> second = () -> {
                start.await(5, TimeUnit.SECONDS);
                return post("/api/bookings", booking("ID-RACE-B", "Suite", N12, N13));
            };
            Future<ResponseEntity<Map>> f1 = pool.submit(first);
            Future<ResponseEntity<Map>> f2 = pool.submit(second);
            start.countDown();   // 同步起跑，不用 Thread.sleep 猜并发

            List<Map> bodies = List.of(f1.get().getBody(), f2.get().getBody());
            long okCount = bodies.stream().filter(b -> Boolean.TRUE.equals(b.get("ok"))).count();

            assertEquals(1, okCount, "恰好一单成功");
            Map loser = bodies.stream().filter(b -> !Boolean.TRUE.equals(b.get("ok"))).findFirst().orElseThrow();
            assertEquals("ROOM_UNAVAILABLE", ((Map) loser.get("error")).get("code"));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM booking_night "
                    + "WHERE room_id = 902 AND stay_date = DATEADD('DAY', 3, CURRENT_DATE)", Integer.class).intValue());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM booking", Integer.class).intValue(),
                    "失败的一单不能留下 booking 行（无半成品订单）");
        } finally {
            pool.shutdownNow();
        }
    }

    /** DS-PERF-01：搜索与查单预热后各 20 次，平均 ≤ 0.5s、单次 ≤ 2s；计时落 CSV 作为证据。 */
    @Test
    @DisplayName("DS-PERF-01：搜索/查单平均 ≤ 500ms、单次 ≤ 2000ms")
    void operationLatencyWithinBudget() throws IOException {
        String bookingNo = String.valueOf(dataOf(post("/api/bookings", booking("ID-PERF-01", "Deluxe", N10, N11)))
                .get("bookingNo"));
        String searchPath = "/api/rooms/search?checkIn=" + N10 + "&checkOut=" + N11 + "&roomCount=1";
        String getPath = "/api/bookings/" + bookingNo;

        for (int i = 0; i < 3; i++) {   // 预热，丢掉 JIT / 连接池首次开销
            get(searchPath);
            get(getPath);
        }

        List<String> csv = new ArrayList<>();
        csv.add("iteration,search_ms,getBooking_ms");
        long searchTotal = 0;
        long getTotal = 0;
        long searchMax = 0;
        long getMax = 0;
        for (int i = 1; i <= 20; i++) {
            long s = timed(searchPath);
            long g = timed(getPath);
            csv.add(i + "," + s + "," + g);
            searchTotal += s;
            getTotal += g;
            searchMax = Math.max(searchMax, s);
            getMax = Math.max(getMax, g);
        }
        writeCsv("TC-DS-PERF-OPS_2026-11-29_customer-ops.csv", csv);

        long searchAvg = searchTotal / 20;
        long getAvg = getTotal / 20;
        assertTrue(searchAvg <= 500 && searchMax <= 2000,
                "搜索平均/最大超预算：avg=" + searchAvg + "ms max=" + searchMax + "ms");
        assertTrue(getAvg <= 500 && getMax <= 2000,
                "查单平均/最大超预算：avg=" + getAvg + "ms max=" + getMax + "ms");
    }

    /** NFR-05 / DS-PERF-04（客人侧）：客人页面必须 ≤ 3 秒看到房态变化，唯一客户侧杠杆是轮询间隔。 */
    @Test
    @DisplayName("NFR-05/DS-PERF-04：客人页面轮询间隔 ≤ 3 秒")
    void guestPagePollsRoomStatusWithinThreeSeconds() {
        String appJs = rest.getForObject("/app.js", String.class);
        assertNotNull(appJs, "静态资源 /app.js 必须可访问");
        Matcher matcher = Pattern.compile("POLL_INTERVAL_MS\\s*=\\s*(\\d+)").matcher(appJs);
        assertTrue(matcher.find(), "app.js 里必须有房态轮询间隔常量 POLL_INTERVAL_MS");
        long interval = Long.parseLong(matcher.group(1));
        assertTrue(interval > 0 && interval <= 3000,
                "轮询间隔必须 ≤ 3000ms（DS-PERF-04），实际 " + interval + "ms");
    }

    /** TC-ADD-03：进程状态不可依赖——只靠数据库也能恢复处理（模拟重启后继续跑 query / expiry job）。 */
    @Test
    @DisplayName("TC-ADD-03：pending payment 不依赖内存状态，可由数据库恢复处理")
    void pendingPaymentIsRecoveredFromDatabase() {
        String bookingNo = String.valueOf(dataOf(post("/api/bookings", booking("ID-ADD-03", "Suite", N11, N12)))
                .get("bookingNo"));
        int bookingId = jdbc.queryForObject("SELECT booking_id FROM booking WHERE booking_number_lookup = ?",
                Integer.class, bookingNumbers.lookup(bookingNo));

        // 直接写库构造「上一进程留下的」待支付订单：pending payment + created_at 已超 15 分钟
        jdbc.update("INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) "
                + "VALUES (9001, ?, NULL, 1200, 'Alipay', 0)", bookingId);
        jdbc.update("UPDATE booking SET created_at = ? WHERE booking_id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(16)), bookingId);

        // 查询能从库里读到 pending（不依赖任何内存里的支付状态）
        Map<String, Object> queried = dataOf(get("/api/payments/9001/query"));
        assertEquals(Boolean.FALSE, queried.get("processed"));

        // 过期 job 从库里选出该订单并取消，房晚释放
        LocalDateTime now = LocalDateTime.now();
        assertEquals(1, expiryService.expireUnpaidBookings(now));
        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM booking WHERE booking_id = ?",
                String.class, bookingId));
        assertEquals(0, countNights(bookingNo), "自动取消后必须释放房晚");
    }

    /* ---- 工具 ---- */

    private Map<String, Object> booking(String identity, String roomType, String checkIn, String checkOut) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "系统测试客");
        body.put("identityNumber", identity);
        body.put("phone", "13900000001");
        body.put("email", identity.toLowerCase() + "@example.com");
        body.put("roomType", roomType);
        body.put("checkIn", checkIn);
        body.put("checkOut", checkOut);
        body.put("roomCount", 1);
        body.put("specialRequests", "系统测试");
        return body;
    }

    private ResponseEntity<Map> get(String path) {
        HttpHeaders headers = new HttpHeaders();
        if (!path.startsWith("/api/rooms/search")) headers.set(HttpHeaders.COOKIE, guestCookie);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    }

    private ResponseEntity<Map> post(String path, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, guestCookie);
        HttpEntity<Object> entity = new HttpEntity<>(body, headers);
        return rest.exchange(path, HttpMethod.POST, entity, Map.class);
    }

    private long timed(String path) {
        long start = System.nanoTime();
        ResponseEntity<Map> res = get(path);
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        assertEquals(200, res.getStatusCode().value());
        assertEquals(Boolean.TRUE, res.getBody().get("ok"));
        return elapsed;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ResponseEntity<Map> res) {
        assertEquals(200, res.getStatusCode().value());
        Map body = res.getBody();
        assertNotNull(body);
        assertTrue(Boolean.TRUE.equals(body.get("ok")), "期望成功 envelope，实际：" + body);
        return (Map<String, Object>) body.get("data");
    }

    private int countNights(String bookingNo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM booking_night bn JOIN booking b "
                + "ON b.booking_id = bn.booking_id WHERE b.booking_number_lookup = ?", Integer.class, bookingNumbers.lookup(bookingNo));
    }

    private static void writeCsv(String fileName, List<String> lines) throws IOException {
        // 写进 target/：构建产物目录，已被 .gitignore 排除，避免每次 mvn test 弄脏 git status（R5）。
        Path dir = Paths.get("target", "evidence", "member-2");
        Files.createDirectories(dir);
        Files.write(dir.resolve(fileName), lines, StandardCharsets.UTF_8);
    }

    private static void assertFalseBody(ResponseEntity<Map> res) {
        assertFalse(Boolean.TRUE.equals(res.getBody().get("ok")));
    }

    /** 未使用但保留：MediaType 常量便于后续加内容协商断言。 */
    @SuppressWarnings("unused")
    private static final MediaType JSON = MediaType.APPLICATION_JSON;
}
