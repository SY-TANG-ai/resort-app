package com.resort.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.adapter.StubMailSender;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 账号安全与入住人字段校验的回归测试（2026-12-13 缺陷修复）。
 *
 * 覆盖两个已复现的问题：
 *  1. 同一邮箱重复提交注册会覆盖未核验账号的密码 —— 任何人只要知道邮箱就能把
 *     别人尚未核验的账号密码改成自己的，等对方核验后即完成接管。
 *  2. 下单时手机号与证件号没有任何格式限制，{@code abc} / {@code !!!} 也能建单。
 */
@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class AccountSecurityTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private StubMailSender mail;

    @Test
    @DisplayName("安全：重复注册不得覆盖未核验账号的密码，且只有原密码才能触发重发")
    void repeatedRegistrationCannotOverwritePassword() throws Exception {
        String email = "no-overwrite-" + System.nanoTime() + "@example.test";

        register(email, "Original@111").andExpect(jsonPath("$.ok").value(true));

        // 换一个密码再来注册：必须是「邮箱已注册」，而不是悄悄改掉密码
        register(email, "Attacker@222")
                .andExpect(jsonPath("$.error.code").value("DUPLICATE_EMAIL"));

        // 用原密码重复提交：视为重发验证码，幂等成功
        register(email, "Original@111").andExpect(jsonPath("$.ok").value(true));

        verify(email, latestCode(email));

        loginJson(email, "Original@111").andExpect(jsonPath("$.ok").value(true));
        loginJson(email, "Attacker@222")
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("校验：手机号格式不合法时在下单边界被拒（含明确错误信息）")
    void malformedPhoneIsRejected() throws Exception {
        MockHttpSession session = loginSession();

        mvc.perform(postJson("/api/bookings", booking("ID-VALID-1", "abc")).session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value(Matchers.containsString("手机号格式不正确")));
    }

    @Test
    @DisplayName("校验：证件号格式不合法时在下单边界被拒（含明确错误信息）")
    void malformedIdentityNumberIsRejected() throws Exception {
        MockHttpSession session = loginSession();

        mvc.perform(postJson("/api/bookings", booking("!!!", "13900000000")).session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value(Matchers.containsString("证件号格式不正确")));

        mvc.perform(postJson("/api/bookings", booking("ID WITH SPACE", "13900000000")).session(session))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value(Matchers.containsString("证件号格式不正确")));
    }

    // ---------------------------------------------------------------- 辅助

    private org.springframework.test.web.servlet.ResultActions register(String email, String password)
            throws Exception {
        return mvc.perform(postJson("/api/account/register", Map.of("email", email, "password", password)));
    }

    private void verify(String email, String code) throws Exception {
        mvc.perform(postJson("/api/account/verify", Map.of("email", email, "code", code)))
                .andExpect(jsonPath("$.ok").value(true));
    }

    private org.springframework.test.web.servlet.ResultActions loginJson(String email, String password)
            throws Exception {
        return mvc.perform(postJson("/api/account/login", Map.of("email", email, "password", password)));
    }

    private MockHttpSession loginSession() throws Exception {
        var result = mvc.perform(postJson("/api/account/login",
                        Map.of("email", "guest@example.test", "password", "Member@123")))
                .andExpect(jsonPath("$.ok").value(true))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private String latestCode(String email) {
        var letters = mail.outbox().stream().filter(letter -> letter.to().equals(email)).toList();
        return letters.get(letters.size() - 1).body().lines().findFirst().orElseThrow().split(": ")[1];
    }

    private Map<String, Object> booking(String identityNumber, String phone) {
        LocalDate arrival = LocalDate.now().plusDays(20);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "Validation Probe");
        body.put("identityNumber", identityNumber);
        body.put("phone", phone);
        body.put("email", "validation-probe@example.test");
        body.put("roomType", "Deluxe");
        body.put("checkIn", arrival.toString());
        body.put("checkOut", arrival.plusDays(1).toString());
        body.put("roomCount", 1);
        return body;
    }

    private MockHttpServletRequestBuilder postJson(String path, Map<?, ?> body) throws Exception {
        return post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    }
}
