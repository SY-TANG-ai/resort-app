package com.resort;

import com.resort.shared.ErrorCode;
import com.resort.shared.Payment;
import com.resort.shared.PriceCalculator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 契约测试：打真实 URL，校验 api-contract.md §1.2 的三份 envelope 形态。
 * 每次 PR 合并前随 mvn test 一起跑（DEV_PLAN §6 第 11 条）。
 * 端点清单与契约 §4 表一致，静态一致性另见 tools/verify_contract.py。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContractTest {

    @Autowired
    private TestRestTemplate rest;

    private static final String[][] ENDPOINTS = {
        {"POST",  "/api/members/register"},
        {"POST",  "/api/members/login"},
        {"POST",  "/api/members/password-reset"},
        {"POST",  "/api/members/{id}/membership"},
        {"POST",  "/api/members/{id}/renew"},
        {"GET",   "/api/members/{id}/quote"},
        {"GET",   "/api/rooms/search"},
        {"PATCH", "/api/rooms/{id}/availability"},
        {"POST",  "/api/bookings"},
        {"GET",   "/api/bookings/{no}"},
        {"POST",  "/api/bookings/{no}/cancel"},
        {"GET",   "/api/admin/bookings"},
        {"PATCH", "/api/bookings/{no}/status"},
        {"POST",  "/api/payments"},
        {"GET",   "/api/payments/{id}/query"},
        {"POST",  "/api/bookings/{no}/refund"},
        {"POST",  "/api/reminders/run"},
        {"POST",  "/api/pms/records"}
    };

    /** S1：18 条端点全部可达，且恒三字段（ok / data / error 都存在）。 */
    @Test
    void everyContractEndpointIsReachableAndReturnsThreeFields() {
        for (String[] ep : ENDPOINTS) {
            String url = ep[1].replace("{id}", "1").replace("{no}", "R20261118001");
            ResponseEntity<Map> res = rest.exchange(url, HttpMethod.valueOf(ep[0]),
                    new HttpEntity<Map<String, Object>>(new HashMap<String, Object>()), Map.class);
            assertEquals(200, res.getStatusCode().value(), ep[0] + " " + url);
            Map body = res.getBody();
            assertNotNull(body, url + " 响应为空");
            assertTrue(body.containsKey("ok"), url + " 缺 ok");
            assertTrue(body.containsKey("data"), url + " 缺 data");
            assertTrue(body.containsKey("error"), url + " 缺 error（三字段必须恒存在）");
            assertEquals(Boolean.TRUE, body.get("ok"), url);
            assertNull(body.get("error"), url + " 成功时 error 必须为 null");
        }
    }

    /** S2：查不到房是正常结果，返回空数组而不是业务失败。 */
    @Test
    void s2EmptyResultIsEmptyArrayNotAnError() {
        ResponseEntity<Map> res = rest.getForEntity("/api/rooms/search?empty=true", Map.class);
        Map body = res.getBody();
        assertNotNull(body);
        assertEquals(Boolean.TRUE, body.get("ok"));
        assertTrue(body.get("data") instanceof List);
        assertTrue(((List) body.get("data")).isEmpty());
        assertNull(body.get("error"));

        ResponseEntity<Map> res2 = rest.getForEntity("/api/admin/bookings?empty=true", Map.class);
        assertTrue(((List) res2.getBody().get("data")).isEmpty());
    }

    /** S3：业务失败仍走 HTTP 200 + envelope，error.code 必须是契约里的合法错误码。 */
    @Test
    void s3BusinessFailureUsesEnvelopeAndKnownCode() {
        ResponseEntity<Map> res = rest.getForEntity(
                "/api/members/1/quote?fail=AMOUNT_MISMATCH", Map.class);
        assertEquals(200, res.getStatusCode().value());
        Map body = res.getBody();
        assertNotNull(body);
        assertEquals(Boolean.FALSE, body.get("ok"));
        assertNull(body.get("data"), "失败时 data 必须为 null");
        Map error = (Map) body.get("error");
        assertEquals("AMOUNT_MISMATCH", error.get("code"));
        assertNotNull(ErrorCode.valueOf((String) error.get("code")));
    }

    /** 计价口径：HALF_UP 取整、全系统唯一 0.9 折扣（契约 §1.5 第 2 条）。 */
    @Test
    void priceCalculatorUsesHalfUpAndSingleDiscount() {
        PriceCalculator calc = new PriceCalculator();
        assertEquals(1600, calc.standardTotal(800, 2, 1));
        assertEquals(1440, calc.memberTotal(1600));
        assertEquals(720, calc.quote(800));
    }

    /** Q6 占位：白名单之外的支付方式必须抛 IllegalArgumentException。 */
    @Test
    void q6PaymentRejectsUnknownMethod() {
        Payment p = new Payment(1, 1, null, 1440, "ALIPAY", false);
        p.processPayment(1440, "ALIPAY");
        assertThrows(IllegalArgumentException.class, () -> p.processPayment(1440, "CASH"));
        assertThrows(IllegalArgumentException.class, () -> p.processPayment(999, "ALIPAY"));
    }
}
