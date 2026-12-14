package com.resort.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.adapter.PaymentGateway;
import com.resort.adapter.StubMailSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 会员费的异步支付链路（2026-12-13）。
 *
 * 背景：真实支付宝的 `pay()` 只创建交易并返回二维码，付款是异步的。
 * 修复前 {@code MemberService} 在「网关还没确认已付」时直接抛 INTERNAL_ERROR，
 * 导致沙箱下买会员 100% 失败；修复后应先返回 {@code processed:false} + {@code paymentUrl}，
 * 不激活会员；再由 confirm 入口在网关确认已付后激活。
 *
 * 这里用 {@code @MockBean} 替换支付网关，复现「先出码、后付款成功」的两个时刻，
 * 不依赖外部网络，也不影响 demo 数据里已有账号的会员状态（测试账号自带唯一邮箱）。
 */
@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        // @MockBean 会让本类拥有独立上下文；若共用 mem:resort-demo，第二个上下文会把
        // demo-data.sql 再执行一遍并撞主键。这里换一个独立内存库，互不影响。
        "spring.datasource.url=jdbc:h2:mem:resort-member-payment;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
class MembershipPaymentSystemTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private StubMailSender mail;
    @MockBean
    private PaymentGateway gateway;

    @Test
    @DisplayName("沙箱：先出码不开通会员，网关确认已付后 confirm 才生效")
    void membershipPurchaseWaitsForGatewayConfirmation() throws Exception {
        MockHttpSession session = registeredAccount();

        // 第一时刻：网关只返回二维码，付款尚未完成
        when(gateway.pay(any())).thenReturn(Map.of("qrCode", "https://qr.alipay.com/system-test", "processed", false));
        when(gateway.query(any(Integer.class))).thenReturn(Map.of("processed", false));

        mvc.perform(postJson("/api/account/membership",
                        Map.of("method", "Alipay", "amount", 100, "plan", "YEAR"))
                        .session(session))
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.processed").value(false))
                .andExpect(jsonPath("$.data.paymentUrl").value("https://qr.alipay.com/system-test"))
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.expiryDate").doesNotExist());

        // 用户尚未付款时确认：仍未开通
        mvc.perform(postJson("/api/account/membership/confirm", Map.of()).session(session))
                .andExpect(jsonPath("$.data.processed").value(false))
                .andExpect(jsonPath("$.data.active").value(false));

        // 第二时刻：用户扫码付款成功，网关查询变为已付
        when(gateway.query(any(Integer.class))).thenReturn(Map.of("processed", true));

        mvc.perform(postJson("/api/account/membership/confirm", Map.of()).session(session))
                .andExpect(jsonPath("$.data.processed").value(true))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.expiryDate").isNotEmpty());

        // 开通后同一 session 立即反映会员资格（DS-RUN-06）
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/account")
                        .session(session))
                .andExpect(jsonPath("$.data.active").value(true));
    }

    /** 注册并核验一个新账号，返回已登录的 session；邮箱带时间戳，避免与其他用例互扰。 */
    private MockHttpSession registeredAccount() throws Exception {
        String email = "member-pay-" + System.nanoTime() + "@example.test";
        String password = "Member@1234";
        mvc.perform(postJson("/api/account/register", Map.of("email", email, "password", password)));
        String code = mail.outbox().stream()
                .filter(letter -> letter.to().equals(email))
                .toList()
                .get(0).body().lines().findFirst().orElseThrow().split(": ")[1];
        mvc.perform(postJson("/api/account/verify", Map.of("email", email, "code", code)));

        var result = mvc.perform(postJson("/api/account/login", Map.of("email", email, "password", password)))
                .andExpect(jsonPath("$.ok").value(true))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MockHttpServletRequestBuilder postJson(String path, Map<?, ?> body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
}
