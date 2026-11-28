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

import java.util.HashMap;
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
 * P1 注意：Service 换成真实逻辑后，下面 ENDPOINTS 里的请求体要换成契约 §4.1 的合法请求，
 * 而不是删掉这个测试。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContractTest {

    @Autowired
    private TestRestTemplate rest;

    /** {方法, URL, 需要的登录：NONE / MEMBER / STAFF} */
    private static final String[][] ENDPOINTS = {
        {"POST",  "/api/members/register", "NONE"},
        {"POST",  "/api/members/login", "NONE"},
        {"POST",  "/api/members/password-reset", "NONE"},
        {"POST",  "/api/members/1/membership", "MEMBER"},
        {"POST",  "/api/members/1/renew", "MEMBER"},
        {"GET",   "/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1", "NONE"},
        {"PATCH", "/api/rooms/1/availability", "STAFF"},
        {"POST",  "/api/bookings", "NONE"},
        {"GET",   "/api/bookings/R20261118001?identityNumber=ID-2024141520286", "NONE"},
        {"POST",  "/api/bookings/R20261118001/cancel", "NONE"},
        {"GET",   "/api/admin/bookings", "STAFF"},
        {"PATCH", "/api/bookings/R20261118001/status", "STAFF"},
        {"POST",  "/api/payments", "NONE"},
        {"GET",   "/api/payments/1/query", "NONE"},
        {"POST",  "/api/bookings/R20261118001/refund", "STAFF"},
        {"POST",  "/api/reminders/run", "NONE"},
        {"POST",  "/api/pms/records", "NONE"},
        {"POST",  "/api/staff/login", "STAFF"}
    };

    /** S1：18 条端点在正确登录后全部可达，且恒三字段（ok / data / error 都存在）。 */
    @Test
    void everyContractEndpointIsReachableAndReturnsThreeFields() {
        String memberCookie = login("/api/members/login", Map.of("email", "rose@example.com", "password", "Member@123"));
        String staffCookie = login("/api/staff/login", Map.of("username", "admin", "password", "Admin@123"));
        for (String[] ep : ENDPOINTS) {
            String cookie = "MEMBER".equals(ep[2]) ? memberCookie : "STAFF".equals(ep[2]) ? staffCookie : null;
            Map<String, Object> body = ep[1].equals("/api/staff/login")
                    ? Map.of("username", "admin", "password", "Admin@123") : new HashMap<>();
            ResponseEntity<Map> res = call(ep[0], ep[1], body, cookie);
            assertEquals(200, res.getStatusCode().value(), ep[0] + " " + ep[1]);
            Map resBody = res.getBody();
            assertNotNull(resBody, ep[1] + " 响应为空");
            assertTrue(resBody.containsKey("ok") && resBody.containsKey("data") && resBody.containsKey("error"),
                    ep[1] + " 缺字段（三字段必须恒存在）");
            assertEquals(Boolean.TRUE, resBody.get("ok"), ep[1] + " " + resBody);
            assertNull(resBody.get("error"), ep[1] + " 成功时 error 必须为 null");
        }
    }

    /** S2：查不到房是正常结果，返回空数组而不是业务失败。 */
    @Test
    void s2EmptyResultIsEmptyArrayNotAnError() {
        Map body = rest.getForEntity(
                "/api/rooms/search?checkIn=2026-12-01&checkOut=2026-12-03&roomCount=1&empty=true", Map.class).getBody();
        assertNotNull(body);
        assertEquals(Boolean.TRUE, body.get("ok"));
        assertTrue(((List) body.get("data")).isEmpty());
        assertNull(body.get("error"));
    }

    /** S3：业务失败仍走 HTTP 200 + envelope，error.code 必须是契约里的合法错误码。 */
    @Test
    void s3BusinessFailureUsesEnvelopeAndKnownCode() {
        ResponseEntity<Map> res = call("POST", "/api/payments?fail=AMOUNT_MISMATCH", new HashMap<>(), null);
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
        assertError(call("GET", "/api/bookings", null, null), 405, "METHOD_NOT_ALLOWED");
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
        assertError(call("POST", "/api/bookings/R20261118001/refund", new HashMap<>(), null), 200, "NOT_STAFF");
        assertError(call("POST", "/api/members/1/membership", new HashMap<>(), null), 200, "NOT_LOGGED_IN");

        String memberCookie = login("/api/members/login", Map.of("email", "rose@example.com", "password", "Member@123"));
        assertError(call("POST", "/api/members/2/renew", new HashMap<>(), memberCookie), 200, "NOT_LOGGED_IN");
        assertError(call("GET", "/api/admin/bookings", null, memberCookie), 200, "NOT_STAFF");

        assertError(call("POST", "/api/staff/login", Map.of("username", "admin", "password", "wrong"), null),
                200, "INVALID_CREDENTIALS");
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

    private void assertError(ResponseEntity<Map> res, int status, String code) {
        assertEquals(status, res.getStatusCode().value(), String.valueOf(res.getBody()));
        Map body = res.getBody();
        assertNotNull(body);
        assertEquals(Boolean.FALSE, body.get("ok"));
        assertNull(body.get("data"));
        assertEquals(code, ((Map) body.get("error")).get("code"));
    }
}
