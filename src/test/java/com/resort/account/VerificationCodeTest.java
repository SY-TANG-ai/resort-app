package com.resort.account;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resort.adapter.StubMailSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 邮件验证码：6 位数字；同一个验证码输错 5 次后作废，重新获取后可以正常使用。 */
@SpringBootTest
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class VerificationCodeTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired StubMailSender mail;

    @Test
    @DisplayName("注册验证码是 6 位数字，输对即可完成验证")
    void codeIsSixDigits() throws Exception {
        String email = "six-digits@example.test";
        post("/api/account/register", Map.of("email", email, "password", "Verified@123"), true);
        String code = latestCode(email);
        assertTrue(code.matches("\\d{6}"), "验证码应为 6 位数字，实际：" + code);
        post("/api/account/verify", Map.of("email", email, "code", code), true);
    }

    @Test
    @DisplayName("输错 5 次后，即使输入正确的验证码也被拒绝；重新获取后新验证码可用")
    void fiveWrongAttemptsInvalidateTheCode() throws Exception {
        String email = "brute-force@example.test";
        post("/api/account/register", Map.of("email", email, "password", "Verified@123"), true);
        String code = latestCode(email);
        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < VerificationCodeLimits.MAX_FAILURES; i++) {
            post("/api/account/verify", Map.of("email", email, "code", wrong), false);
        }
        post("/api/account/verify", Map.of("email", email, "code", code), false);

        post("/api/account/register", Map.of("email", email, "password", "Verified@123"), true);   // 重新获取
        String fresh = latestCode(email);
        post("/api/account/verify", Map.of("email", email, "code", fresh), true);
    }

    private void post(String path, Map<String, String> body, boolean ok) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(jsonPath("$.ok").value(ok));
    }

    private String latestCode(String email) {
        var letters = mail.outbox().stream().filter(l -> l.to().equals(email)).toList();
        return letters.get(letters.size() - 1).body().lines().findFirst().orElseThrow().split(": ")[1];
    }

    /** 和 AccountService.MAX_CODE_FAILURES 保持一致（那个常量是包内可见的，这里同包直接引用）。 */
    static final class VerificationCodeLimits {
        static final int MAX_FAILURES = AccountService.MAX_CODE_FAILURES;
    }
}
