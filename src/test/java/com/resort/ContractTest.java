package com.resort;

import com.resort.shared.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 契约测试：打真实 URL，校验 api-contract.md §1.1 / §1.2 的状态码和三字段 envelope。
 * 每次合并 main 前随 mvn test 一起跑。端点清单与契约 §4 表一致。
 *
 * 阶段 B 起 Service 换成真实逻辑，S1 里的请求体已按契约 §4.1 换成合法请求，
 * 并按「建单 → 查单 → 延住 → 付款 → 改状态 → 取消 → 退款」的依赖顺序执行（原先是空 body 逐一打点）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContractTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private com.resort.adapter.StubMailSender mail;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    /** S1：20 条端点在正确登录后全部可达，且恒三字段（ok / data / error 都存在）；C-02 走 login 辅助，C-21 单列断言纯文本。 */
    @Test
    void everyContractEndpointIsReachableAndReturnsThreeFields() {
        String memberCookie = login("/api/account/login", Map.of("email", "rose@example.com", "password", "Member@123"));
        String staffCookie = login("/api/staff/login", Map.of("username", "admin", "password", "Admin@123"));

        var stayFrom = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(4);
        for (int offset = 0; offset < 4; offset++) {
            jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (3, ?, 'AVAILABLE', 1200)",
                    java.sql.Date.valueOf(stayFrom.plusDays(offset)));
        }
        // C-09 使用有效会员账号建单，入住人独立保存。
        Map<String, Object> createBody = new LinkedHashMap<>();
        createBody.put("name", "契约测试客");
        createBody.put("identityNumber", "ID-CONTRACT-01");
        createBody.put("phone", "13900000000");
        createBody.put("email", "contract@example.com");
        createBody.put("roomType", "Suite");
        createBody.put("checkIn", stayFrom.toString());
        createBody.put("checkOut", stayFrom.plusDays(1).toString());
        createBody.put("roomCount", 1);
        Map<String, Object> created = dataOf(call("POST", "/api/bookings", createBody, memberCookie));
        String bookingNo = String.valueOf(created.get("bookingNo"));
        int total = ((Number) created.get("total")).intValue();

        // 其余端点按依赖顺序逐条打点，每条都必须 200 + 三字段 + ok=true。
        assertThreeFields(call("POST", "/api/account/register",
                Map.of("email", "newbie@example.com", "password", "Passw0rd!"), null));
        var letter = mail.outbox().stream().filter(m -> m.to().equals("newbie@example.com")).reduce((first, second) -> second).orElseThrow();
        String code = letter.body().lines().findFirst().orElseThrow().split(": ")[1];
        assertThreeFields(call("POST", "/api/account/verify", Map.of("email", "newbie@example.com", "code", code), null));
        String newbieCookie = login("/api/account/login", Map.of("email", "newbie@example.com", "password", "Passw0rd!"));
        assertThreeFields(call("POST", "/api/account/reset-request", Map.of("email", "newbie@example.com"), null));
        assertThreeFields(call("POST", "/api/account/membership",
                Map.of("method", "Alipay", "amount", 100, "plan", "YEAR"), newbieCookie));
        assertThreeFields(call("POST", "/api/members/1/renew",
                Map.of("method", "Alipay", "amount", 100, "plan", "YEAR"), memberCookie));
        assertThreeFields(call("GET", "/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1", null, null));
        assertThreeFields(call("PATCH", "/api/rooms/1/availability",
                Map.of("date", java.time.LocalDate.now().plusDays(1).toString(), "status", "AVAILABLE", "price", 800), staffCookie));   // 契约 §4.1：date/status/price 必填

        assertThreeFields(call("GET", "/api/bookings/" + bookingNo, null, memberCookie));
        assertThreeFields(call("PATCH", "/api/bookings/" + bookingNo + "/extend",
                Map.of("newCheckOut", stayFrom.plusDays(2).toString()), staffCookie));
        int paymentId = ((Number) dataOf(call("POST", "/api/payments",
                Map.of("bookingNo", bookingNo, "method", "Alipay", "amount", total), memberCookie)).get("paymentId")).intValue();
        assertThreeFields(call("GET", "/api/payments/" + paymentId + "/query", null, memberCookie));
        assertThreeFields(call("GET", "/api/admin/bookings", null, staffCookie));
        assertThreeFields(call("GET", "/api/admin/rooms?from=2026-12-01&to=2026-12-02", null, staffCookie));
        assertThreeFields(call("PATCH", "/api/bookings/" + bookingNo + "/status",
                Map.of("status", "CHECKED_IN"), staffCookie));
        // C-11 取消改用 seed 单 R20261118001（RESERVED）：上面新单已迁到 CHECKED_IN，不能再取消
        jdbc.update("INSERT INTO account_booking (booking_id, account_id) SELECT 1, account_id FROM account WHERE email = ?",
                "rose@example.com");
        assertThreeFields(call("POST", "/api/bookings/R20261118001/cancel", null, memberCookie));
        assertThreeFields(call("POST", "/api/bookings/R20261118001/refund",
                Map.of("amount", 1440, "reason", "CANCELLED"), staffCookie));

        assertThreeFields(call("POST", "/api/reminders/run", Map.of("date", "2026-11-30"), null));
        assertThreeFields(call("POST", "/api/pms/records",
                Map.of("recordType", "ROOM_CHANGE", "payload", Map.of()), null));
        assertThreeFields(call("POST", "/api/staff/login",
                Map.of("username", "admin", "password", "Admin@123"), null));
        // C-23 登出放最后：它会清掉 staffCookie 的 role，之后再无 staff 调用
        assertThreeFields(call("POST", "/api/staff/logout", Map.of(), staffCookie));
    }

    /**
     * C-21：全站唯一不返回 envelope 的端点（支付宝异步通知）。
     * 支付宝只认纯文本 success / failure，回 JSON 会被判为处理失败并无限重试，所以这里断言 text/plain 且正文不是 JSON。
     * seed 的 payment 1 存在，桩验签口径是 sign=SIGN_OK。
     */
    @Test
    void alipayNotifyReturnsPlainTextNotEnvelope() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("out_trade_no", "1");
        form.add("trade_status", "TRADE_SUCCESS");
        form.add("sign", "SIGN_OK");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

        ResponseEntity<String> res = rest.postForEntity("/api/payments/alipay/notify",
                new HttpEntity<>(form, headers), String.class);

        assertEquals(200, res.getStatusCode().value());
        assertEquals("success", res.getBody());
        assertTrue(res.getHeaders().getContentType() != null
                        && res.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_PLAIN),
                "必须是 text/plain，实际：" + res.getHeaders().getContentType());
    }

    /** S2：查不到房是正常结果，返回空数组而不是业务失败（seed 只开放到 12 月，取 2027 年即无任何可售房型）。 */
    @Test
    void s2EmptyResultIsEmptyArrayNotAnError() {
        Map body = rest.getForEntity(
                "/api/rooms/search?checkIn=2027-01-01&checkOut=2027-01-03&roomCount=1", Map.class).getBody();
        assertNotNull(body);
        assertEquals(Boolean.TRUE, body.get("ok"));
        assertTrue(((List) body.get("data")).isEmpty());
        assertNull(body.get("error"));
    }

    /** S3：业务失败仍走 HTTP 200 + envelope，error.code 必须是契约里的合法错误码（提交金额与订单总额不符）。 */
    @Test
    void s3BusinessFailureUsesEnvelopeAndKnownCode() {
        String cookie = login("/api/account/login", Map.of("email", "rose@example.com", "password", "Member@123"));
        var date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2);
        jdbc.update("INSERT INTO room_availability (room_id, stay_date, status, price) VALUES (2, ?, 'AVAILABLE', 500)",
                java.sql.Date.valueOf(date));
        String bookingNo = (String) dataOf(call("POST", "/api/bookings", Map.of(
                "name", "Amount Test", "identityNumber", "CONTRACT-AMOUNT-ID", "phone", "13900000000",
                "email", "amount@example.test", "roomType", "Standard", "roomCount", 1,
                "checkIn", date.toString(), "checkOut", date.plusDays(1).toString()), cookie)).get("bookingNo");
        ResponseEntity<Map> res = call("POST", "/api/payments",
                Map.of("bookingNo", bookingNo, "method", "Alipay", "amount", 1), cookie);
        assertEquals(200, res.getStatusCode().value());
        Map body = res.getBody();
        assertEquals(Boolean.FALSE, body.get("ok"));
        assertNull(body.get("data"), "失败时 data 必须为 null");
        Map error = (Map) body.get("error");
        assertEquals("AMOUNT_MISMATCH", error.get("code"));
        assertNotNull(ErrorCode.valueOf((String) error.get("code")));
    }

    /** 契约 §1.1：参数不对 400、地址不存在 404、方式不对 405，而且不把 Java 报错原文给用户。 */
    @Test
    void httpStatusCodesFollowContract() {
        assertError(call("GET", "/api/nope", null, null), 404, "NOT_FOUND");
        assertError(call("GET", "/api/payments", null, null), 405, "METHOD_NOT_ALLOWED");
        assertError(call("GET", "/api/payments/abc/query", null, null), 400, "VALIDATION_ERROR");
        assertError(call("GET", "/api/rooms/search?checkIn=2026-12-01", null, null), 400, "VALIDATION_ERROR");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> badJson = rest.exchange("/api/bookings", HttpMethod.POST,
                new HttpEntity<>("{bad", headers), Map.class);
        assertError(badJson, 400, "VALIDATION_ERROR");
        String message = (String) ((Map) badJson.getBody().get("error")).get("message");
        assertTrue(!message.contains("JSON parse error"), "不能把 Java 报错原文给用户：" + message);
    }

    /** 搜房参数校验：退房早于入住、房间数小于 1 都是 400。 */
    @Test
    void searchRejectsInvalidDatesAndRoomCount() {
        assertError(call("GET", "/api/rooms/search?checkIn=2026-12-03&checkOut=2026-12-01&roomCount=1", null, null),
                400, "VALIDATION_ERROR");
        assertError(call("GET", "/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-01&roomCount=1", null, null),
                400, "VALIDATION_ERROR");
        assertError(call("GET", "/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=0", null, null),
                400, "VALIDATION_ERROR");
    }

    /** 没登录不能用管理端接口；会员只能操作自己的账号；管理员密码错误被拒。 */
    @Test
    void loginIsRequiredWhereTheContractSaysSo() {
        assertError(call("GET", "/api/admin/bookings", null, null), 200, "NOT_STAFF");
        // 未登录的退款：body 必须合法才能穿过 @Valid，落到 SessionGuard 的 NOT_STAFF
        assertError(call("POST", "/api/bookings/R20261118001/refund",
                Map.of("amount", 100, "reason", "TEST"), null), 200, "NOT_STAFF");
        // 会员端点改成 DTO 校验后，body 必须合法才能穿过 @Valid 落到 SessionGuard；
        // 这里要验的是「没登录/操作别人账号被拒」，所以给合法 body、不给 cookie。
        assertError(call("POST", "/api/members/1/membership",
                Map.of("method", "Alipay", "amount", 100, "plan", "YEAR"), null), 200, "NOT_LOGGED_IN");

        String memberCookie = login("/api/account/login", Map.of("email", "rose@example.com", "password", "Member@123"));
        assertError(call("POST", "/api/members/2/renew",
                Map.of("method", "Alipay", "amount", 100, "plan", "YEAR"), memberCookie), 200, "NOT_LOGGED_IN");
        assertError(call("GET", "/api/admin/bookings", null, memberCookie), 200, "NOT_STAFF");

        assertError(call("POST", "/api/staff/login", Map.of("username", "admin", "password", "wrong"), null),
                200, "INVALID_CREDENTIALS");
    }

    /** NFR-03：密码哈希绝不出现在任何响应里（Member 域实现后才真正有意义）。 */
    @Test
    void passwordNeverAppearsInMemberResponses() {
        ResponseEntity<Map> res = call("POST", "/api/account/login",
                Map.of("email", "rose@example.com", "password", "Member@123"), null);
        String raw = String.valueOf(res.getBody());
        assertEquals(Boolean.TRUE, res.getBody().get("ok"), raw);
        assertTrue(!raw.toLowerCase().contains("password"), "响应里出现了 password 字段：" + raw);
        assertTrue(!raw.contains("$2a$") && !raw.contains("$2b$"), "响应里出现了哈希：" + raw);
    }

    // ---------- helpers ----------

    private ResponseEntity<Map> call(String method, String url, Map<String, Object> body, String cookie) {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return rest.exchange(url, HttpMethod.valueOf(method), new HttpEntity<>(body, headers), Map.class);
    }

    /** 登录并返回 session cookie（TestRestTemplate 默认不保存 cookie，所以手动带）。 */
    private String login(String url, Map<String, Object> body) {
        ResponseEntity<Map> res = call("POST", url, body, null);
        assertEquals(Boolean.TRUE, res.getBody().get("ok"), url + " 登录失败：" + res.getBody());
        String setCookie = res.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie, url + " 没有返回 session cookie");
        return setCookie.split(";")[0];
    }

    /** 断言 200 + 恒三字段 + ok=true，并返回 data。 */
    private Map<String, Object> dataOf(ResponseEntity<Map> res) {
        assertThreeFields(res);
        Map body = res.getBody();
        return (Map<String, Object>) body.get("data");
    }

    /** 成功响应必须 HTTP 200，且 ok / data / error 三个 key 恒存在（契约 §1.2）。 */
    private void assertThreeFields(ResponseEntity<Map> res) {
        assertEquals(200, res.getStatusCode().value(), String.valueOf(res.getBody()));
        Map body = res.getBody();
        assertNotNull(body, "响应为空");
        assertTrue(body.containsKey("ok") && body.containsKey("data") && body.containsKey("error"),
                "缺字段（三字段必须恒存在）：" + body);
        assertEquals(Boolean.TRUE, body.get("ok"), String.valueOf(body));
        assertNull(body.get("error"), "成功时 error 必须为 null：" + body);
    }

    private void assertError(ResponseEntity<Map> res, int status, String code) {
        assertEquals(status, res.getStatusCode().value(), String.valueOf(res.getBody()));
        Map body = res.getBody();
        assertNotNull(body);
        assertEquals(Boolean.FALSE, body.get("ok"));
        assertNull(body.get("data"));
        assertEquals(code, ((Map) body.get("error")).get("code"));
    }
}
