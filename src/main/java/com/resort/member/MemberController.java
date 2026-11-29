package com.resort.member;

import com.resort.shared.ApiResponse;
import com.resort.shared.Member;
import com.resort.web.SessionGuard;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * C-01 ~ C-05 五个会员端点（api-contract.md §4）。请求字段见契约 §4.1，DTO 在 MemberDtos。
 *
 * Controller 只做三件事：接收并校验请求（@Valid）、检查登录、把返回值包进 envelope。
 * 业务规则全在 MemberService；本类不读 StubFixtures，也没有 ?fail 后门（开发指南 §4 判定标准第 4 条）。
 */
@RestController
public class MemberController {

    /**
     * 会员状态在 session 里的键。DS-RUN-06 / FR-10 要求支付成功后当前 session 立刻反映 ACTIVE，
     * 而 web/SessionGuard 属成员 2，集成时这两个常量应挪进去，这里先放在本类内避免越界。
     */
    private static final String SESSION_MEMBER_STATUS = "memberStatus";
    private static final String SESSION_MEMBER_EXPIRY = "memberExpiry";

    private final MemberService memberService;
    /**
     * 与 Service 用同一个 Clock 判断「是否仍在有效期内」。
     * 若这里直接调 LocalDate.now()，一旦注入固定 Clock（测试、演示），
     * 响应里的 active 会和 Service 的判断打架（DEF-08）。
     */
    private final Clock clock;

    public MemberController(MemberService memberService, Clock clock) {
        this.memberService = memberService;
        this.clock = clock;
    }

    /** C-01 · POST /api/members/register */
    @PostMapping("/api/members/register")
    public ApiResponse<Object> register(@Valid @RequestBody MemberDtos.RegisterRequest body) {
        Member member = memberService.register(body);
        return ApiResponse.ok(row(
                "memberId", member.getGuestId(),
                "email", member.getEmail()));
    }

    /** C-02 · POST /api/members/login — 成功后把 memberId 与会员状态写进 session */
    @PostMapping("/api/members/login")
    public ApiResponse<Object> login(@Valid @RequestBody MemberDtos.LoginRequest body, HttpSession session) {
        LoginResult result = memberService.login(body);
        session.setAttribute(SessionGuard.MEMBER_ID, result.memberId());
        session.setAttribute(SESSION_MEMBER_STATUS, result.active() ? Member.STATUS_ACTIVE : Member.STATUS_EXPIRED);
        return ApiResponse.ok(row(
                "memberId", result.memberId(),
                "isMember", result.active(),
                "resetOffered", result.resetOffered()));
    }

    /** C-03 · POST /api/members/password-reset — 邮件发临时密码 */
    @PostMapping("/api/members/password-reset")
    public ApiResponse<Object> resetPassword(@Valid @RequestBody MemberDtos.PasswordResetRequest body) {
        boolean sent = memberService.requestPasswordReset(body);
        return ApiResponse.ok(row(
                "email", body.email(),
                "sent", sent));
    }

    /** C-04 · POST /api/members/{id}/membership — 只能给自己买 */
    @PostMapping("/api/members/{id}/membership")
    public ApiResponse<Object> buyMembership(@PathVariable("id") int id,
                                             @Valid @RequestBody MemberDtos.MembershipRequest body,
                                             HttpSession session) {
        SessionGuard.requireMember(session, id);
        Member member = memberService.buyMembership(id, body);
        refreshMembershipSession(session, member);
        return ApiResponse.ok(membershipRow(member, body.amount()));
    }

    /** C-05 · POST /api/members/{id}/renew — 只能给自己续费 */
    @PostMapping("/api/members/{id}/renew")
    public ApiResponse<Object> renew(@PathVariable("id") int id,
                                     @Valid @RequestBody MemberDtos.MembershipRequest body,
                                     HttpSession session) {
        SessionGuard.requireMember(session, id);
        Member member = memberService.renew(id, body);
        refreshMembershipSession(session, member);
        return ApiResponse.ok(membershipRow(member, body.amount()));
    }

    // ---------- 辅助 ----------

    /** DS-RUN-06：购买/续费成功后刷新同一个 session，不用重新登录就能看到会员价。 */
    private void refreshMembershipSession(HttpSession session, Member member) {
        session.setAttribute(SESSION_MEMBER_STATUS, member.getMembershipStatus());
        session.setAttribute(SESSION_MEMBER_EXPIRY,
                member.getExpiryDate() == null ? null : member.getExpiryDate().toString());
    }

    /** C-04 / C-05 共用的成功响应：memberId, expiryDate, active, amount */
    private Map<String, Object> membershipRow(Member member, double amount) {
        return row(
                "memberId", member.getGuestId(),
                "expiryDate", member.getExpiryDate() == null ? null : member.getExpiryDate().toString(),
                "active", member.isActiveOn(LocalDate.now(clock)),
                "amount", (int) Math.round(amount));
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
