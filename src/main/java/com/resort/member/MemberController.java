package com.resort.member;

import com.resort.shared.ApiResponse;
import com.resort.shared.Guest;
import com.resort.shared.Member;
import com.resort.web.SessionGuard;
import com.resort.web.StubGate;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生（C-01 ~ C-05），请求字段见契约 §4.1。
 * Controller 只做三件事：取参数、检查登录、把返回值包进 envelope；业务规则都在 MemberService。
 */
@RestController
public class MemberController {

    private final MemberService memberService;

    public MemberController(MemberService memberService) {
        this.memberService = memberService;
    }

    /** C-01 · POST /api/members/register */
    @PostMapping("/api/members/register")
    public ApiResponse<Object> register(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> req = params(body);

        Guest guest = new Guest(0,
                text(req, "name"),
                text(req, "identityNumber"),
                text(req, "phone"),
                text(req, "email"));

        Member member = memberService.register(text(req, "email"), text(req, "password"), guest);
        return ApiResponse.ok(row(
                "memberId", member.getGuestId(),
                "email", member.getEmail()));
    }

    /** C-02 · POST /api/members/login — 成功后把 memberId 写进 session */
    @PostMapping("/api/members/login")
    public ApiResponse<Object> login(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        Map<String, Object> req = params(body);

        LoginResult result = memberService.login(text(req, "email"), text(req, "password"));
        Member member = result.member();
        session.setAttribute(SessionGuard.MEMBER_ID, member.getGuestId());

        return ApiResponse.ok(row(
                "memberId", member.getGuestId(),
                "isMember", member.isActiveOn(LocalDate.now()),
                "resetOffered", result.resetOffered()));
    }

    /** C-03 · POST /api/members/password-reset — 邮件发临时密码 */
    @PostMapping("/api/members/password-reset")
    public ApiResponse<Object> resetPassword(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        Map<String, Object> req = params(body);

        boolean sent = memberService.requestPasswordReset(text(req, "email"));
        return ApiResponse.ok(row(
                "email", text(req, "email"),
                "sent", sent));
    }

    /** C-04 · POST /api/members/{id}/membership — 只能给自己买 */
    @PostMapping("/api/members/{id}/membership")
    public ApiResponse<Object> buyMembership(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireMember(session, id);
        Map<String, Object> req = params(body);

        double amount = number(req, "amount");
        Member member = memberService.buyMembership(id, text(req, "method"), amount);
        return ApiResponse.ok(membershipRow(member, amount));
    }

    /** C-05 · POST /api/members/{id}/renew — 只能给自己续费 */
    @PostMapping("/api/members/{id}/renew")
    public ApiResponse<Object> renew(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @PathVariable("id") int id,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        SessionGuard.requireMember(session, id);
        Map<String, Object> req = params(body);

        double amount = number(req, "amount");
        Member member = memberService.renew(id, text(req, "method"), amount);
        return ApiResponse.ok(membershipRow(member, amount));
    }

    // ---------- 辅助 ----------

    /** C-04 / C-05 共用的成功响应：memberId, expiryDate, active, amount */
    private static Map<String, Object> membershipRow(Member member, double amount) {
        return row(
                "memberId", member.getGuestId(),
                "expiryDate", member.getExpiryDate() == null ? null : member.getExpiryDate().toString(),
                "active", member.isActiveOn(LocalDate.now()),
                "amount", (int) Math.round(amount));
    }

    private static Map<String, Object> params(Map<String, Object> body) {
        return body == null ? Collections.<String, Object>emptyMap() : body;
    }

    private static String text(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** 金额在契约里是数字（元），Q6 用 double 接。 */
    private static double number(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        if (v == null || String.valueOf(v).trim().isEmpty()) {
            return Double.NaN; // 交给 Q6 判金额不符，保持错误码统一
        }
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** key/value 交替拼一个有序 Map，保证 JSON key 顺序与契约 §5 一致。 */
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
