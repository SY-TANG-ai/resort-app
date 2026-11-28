package com.resort.member;

import com.resort.shared.ApiResponse;
import com.resort.web.SessionGuard;
import com.resort.web.StubGate;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 端点路径与方法名由 api-contract.md §4 表派生，一条注解 = 表里一行；请求字段见契约 §4.1。
 * 类上故意不写 @RequestMapping，方便对照契约肉眼核对。
 * C-06（会员报价）已删除：会员价由搜房结果 C-07 的 memberPrice 给出。
 */
@RestController
public class MemberController {

    @Autowired
    private MemberService memberService;

    /** C-01 · POST /api/members/register */
    @PostMapping("/api/members/register")
    public ApiResponse<Object> register(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(memberService.register(body));
    }

    /** C-02 · POST /api/members/login — 成功后把 memberId 写进 session */
    @PostMapping("/api/members/login")
    public ApiResponse<Object> login(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body,
            HttpSession session) {
        StubGate.failIfRequested(fail);
        Map<String, Object> data = memberService.login(body);
        session.setAttribute(SessionGuard.MEMBER_ID, data.get("memberId"));
        return ApiResponse.ok(data);
    }

    /** C-03 · POST /api/members/password-reset — 邮件发临时密码 */
    @PostMapping("/api/members/password-reset")
    public ApiResponse<Object> resetPassword(
            @RequestParam(name = "fail", required = false, defaultValue = "") String fail,
            @RequestBody(required = false) Map<String, Object> body) {
        StubGate.failIfRequested(fail);
        return ApiResponse.ok(memberService.resetPassword(body));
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
        return ApiResponse.ok(memberService.buyMembership(body));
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
        return ApiResponse.ok(memberService.renew(body));
    }
}
