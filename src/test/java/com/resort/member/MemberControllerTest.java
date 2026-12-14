package com.resort.member;

import com.resort.shared.Member;
import com.resort.web.SessionGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Member 端点的 Web 层组件测试（测试指南 §3 分工表、阶段 3）：@WebMvcTest + MockMvc。
 * 重点验证三件 Controller 才负责的事：
 *  1) path 里的 memberId 确实传进 Service（防止 v2 空壳那种丢参问题）；
 *  2) 登录成功把 memberId 写进 session；
 *  3) 购买/续费成功后同一个 session 的会员状态被刷新（DS-RUN-06 / FR-10）。
 *
 * 覆盖：FR-08、FR-10、DS-ARCH-05、TC-ADD-02 的边界校验。
 */
@WebMvcTest(MemberController.class)
class MemberControllerTest {

    /**
     * 给 Controller 注入固定 Clock（与 MemberServiceTest 用同一个时刻）。
     * @WebMvcTest 不会加载 booking 包里的 resortClock，所以这里自己提供一个。
     */
    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock memberTestClock() {
            return Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        }
    }

    @Autowired
    private MockMvc mvc;
    @MockBean
    private MemberService memberService;



    @Test
    @DisplayName("FR-10 / DS-RUN-06：购买会员后同一 session 立刻反映 ACTIVE，无需重新登录")
    void buyMembershipRefreshesSession() throws Exception {
        LocalDate expiry = LocalDate.of(2027, 11, 29);
        given(memberService.buyMembership(eq(1), any())).willReturn(
                new MemberService.MembershipPurchase(new Member(1, "rose@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, expiry), 5, 100, true, null));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 1);

        mvc.perform(post("/api/members/1/membership")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"YEAR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(1))
                .andExpect(jsonPath("$.data.active").value(true))
                .andExpect(jsonPath("$.data.expiryDate").value("2027-11-29"))
                .andExpect(jsonPath("$.data.amount").value(100));

        assertEquals(Member.STATUS_ACTIVE, session.getAttribute(SessionGuard.MEMBER_STATUS));
        assertEquals("2027-11-29", session.getAttribute(SessionGuard.MEMBER_EXPIRY));
    }

    @Test
    @DisplayName("FR-10：路径里的 memberId 确实传进 Service（防止丢参）")
    void buyMembershipPassesPathIdToService() throws Exception {
        given(memberService.buyMembership(eq(7), any())).willReturn(
                new MemberService.MembershipPurchase(new Member(7, "seven@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, LocalDate.of(2027, 1, 1)), 6, 100, true, null));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 7);

        mvc.perform(post("/api/members/7/membership")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"YEAR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(7));
    }

    @Test
    @DisplayName("C-04 鉴权：没登录时返回 NOT_LOGGED_IN，且不调用 Service")
    void buyMembershipRequiresLogin() throws Exception {
        mvc.perform(post("/api/members/1/membership")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"YEAR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));

        org.mockito.Mockito.verifyNoInteractions(memberService);
    }

    @Test
    @DisplayName("C-04 鉴权：登录了但不是自己的账号，同样被拒")
    void buyMembershipRejectsOtherMember() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 2);

        mvc.perform(post("/api/members/1/membership")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"YEAR\"}"))
                .andExpect(jsonPath("$.error.code").value("NOT_LOGGED_IN"));
    }



    @Test
    @DisplayName("契约 §1.4：会员档位只接受 MONTH / YEAR，非法值在边界返回 400")
    void unknownPlanIsRejectedAtBoundary() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 1);

        mvc.perform(post("/api/members/1/membership")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"WEEK\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }


    @Test
    @DisplayName("异步支付：出码时 processed=false、带 paymentUrl，且不改 session")
    void pendingPurchaseLeavesSessionUntouched() throws Exception {
        given(memberService.buyMembership(eq(1), any())).willReturn(
                new MemberService.MembershipPurchase(
                        new Member(1, "rose@example.com", "$2a$10$hash", 0, Member.STATUS_NONE, null),
                        5, 100, false, "https://qr.alipay.com/test"));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 1);

        mvc.perform(post("/api/members/1/membership")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"Alipay\",\"amount\":100,\"plan\":\"YEAR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processed").value(false))
                .andExpect(jsonPath("$.data.paymentUrl").value("https://qr.alipay.com/test"))
                .andExpect(jsonPath("$.data.active").value(false));

        assertNull(session.getAttribute(SessionGuard.MEMBER_STATUS),
                "未付款不得把会员状态写进 session");
    }

    @Test
    @DisplayName("异步支付：confirm 端点返回 processed=true 并刷新 session")
    void confirmEndpointActivatesAndRefreshesSession() throws Exception {
        LocalDate expiry = LocalDate.of(2027, 12, 13);
        given(memberService.confirmMembership(1)).willReturn(
                new MemberService.MembershipPurchase(
                        new Member(1, "rose@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, expiry),
                        5, 100, true, null));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(SessionGuard.MEMBER_ID, 1);

        mvc.perform(post("/api/members/1/membership/confirm").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processed").value(true))
                .andExpect(jsonPath("$.data.active").value(true));

        assertEquals("2027-12-13", session.getAttribute(SessionGuard.MEMBER_EXPIRY));
    }
}
