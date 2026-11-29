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

    private static final String MEMBER_STATUS_KEY = "memberStatus";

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
    @DisplayName("FR-08：注册返回 memberId 与 email，envelope 三字段齐全")
    void registerReturnsMemberIdAndEmail() throws Exception {
        given(memberService.register(any())).willReturn(
                new Member(3, "new@example.com", "$2a$10$hash", 0, Member.STATUS_NONE, null));

        mvc.perform(post("/api/members/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"password\":\"Secret@123\",\"name\":\"新客\","
                                + "\"identityNumber\":\"ID-NEW-01\",\"phone\":\"13800000001\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.data.memberId").value(3))
                .andExpect(jsonPath("$.data.email").value("new@example.com"))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    @Test
    @DisplayName("FR-09：登录成功把 memberId 写进 session，并返回会员状态与 resetOffered")
    void loginWritesMemberIdIntoSession() throws Exception {
        given(memberService.login(any())).willReturn(new LoginResult(1, true, false));
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/api/members/login")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"rose@example.com\",\"password\":\"Member@123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(1))
                .andExpect(jsonPath("$.data.isMember").value(true))
                .andExpect(jsonPath("$.data.resetOffered").value(false));

        assertEquals(1, session.getAttribute(SessionGuard.MEMBER_ID));
    }

    @Test
    @DisplayName("FR-10 / DS-RUN-06：购买会员后同一 session 立刻反映 ACTIVE，无需重新登录")
    void buyMembershipRefreshesSession() throws Exception {
        LocalDate expiry = LocalDate.of(2027, 11, 29);
        given(memberService.buyMembership(eq(1), any())).willReturn(
                new Member(1, "rose@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, expiry));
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

        assertEquals(Member.STATUS_ACTIVE, session.getAttribute(MEMBER_STATUS_KEY));
        assertEquals("2027-11-29", session.getAttribute("memberExpiry"));
    }

    @Test
    @DisplayName("FR-10：路径里的 memberId 确实传进 Service（防止丢参）")
    void buyMembershipPassesPathIdToService() throws Exception {
        given(memberService.buyMembership(eq(7), any())).willReturn(
                new Member(7, "seven@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, LocalDate.of(2027, 1, 1)));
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
    @DisplayName("TC-ADD-02：密码不足 8 位在 HTTP 边界返回 400 VALIDATION_ERROR")
    void shortPasswordIsRejectedAtBoundary() throws Exception {
        mvc.perform(post("/api/members/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"password\":\"1234567\",\"name\":\"新客\","
                                + "\"identityNumber\":\"ID-NEW-01\",\"phone\":\"13800000001\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("TC-ADD-02：邮箱格式非法同样在边界被拒")
    void malformedEmailIsRejectedAtBoundary() throws Exception {
        mvc.perform(post("/api/members/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"password\":\"Member@123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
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
}
