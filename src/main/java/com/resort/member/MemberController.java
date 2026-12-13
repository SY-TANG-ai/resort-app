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
 * 业务规则全在 MemberService；本类没有任何调试后门。
 */
@RestController
public class MemberController {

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

    /** C-04 · POST /api/members/{id}/membership — 只能给自己买 */
    @PostMapping("/api/members/{id}/membership")
    public ApiResponse<Object> buyMembership(@PathVariable("id") int id,
                                             @Valid @RequestBody MemberDtos.MembershipRequest body,
                                             HttpSession session) {
        SessionGuard.requireMember(session, id);
        return purchase(memberService.buyMembership(id, body), session);
    }

    /** C-05 · POST /api/members/{id}/renew — 只能给自己续费 */
    @PostMapping("/api/members/{id}/renew")
    public ApiResponse<Object> renew(@PathVariable("id") int id,
                                     @Valid @RequestBody MemberDtos.MembershipRequest body,
                                     HttpSession session) {
        SessionGuard.requireMember(session, id);
        return purchase(memberService.renew(id, body), session);
    }

    /** C-04 / C-05 的异步确认：付款完成后由前端调用，网关确认已付才开通会员。 */
    @PostMapping("/api/members/{id}/membership/confirm")
    public ApiResponse<Object> confirmMembership(@PathVariable("id") int id,
                                                 HttpSession session) {
        SessionGuard.requireMember(session, id);
        return purchase(memberService.confirmMembership(id), session);
    }

    // ---------- 辅助 ----------

    /**
     * 购买 / 续费 / 确认三个入口共用的响应组装。
     *
     * processed=false 时**不刷新 session**：会员此刻还没开通，写进 session 会让页面
     * 提前显示会员价（DS-RUN-06 要求的是「开通后不用重新登录」）。
     */
    private ApiResponse<Object> purchase(MemberService.MembershipPurchase result, HttpSession session) {
        if (result.processed()) {
            refreshMembershipSession(session, result.member());
        }
        Member member = result.member();
        Map<String, Object> data = row(
                "memberId", member.getGuestId(),
                "expiryDate", member.getExpiryDate() == null ? null : member.getExpiryDate().toString(),
                "active", result.processed() && member.isActiveOn(LocalDate.now(clock)),
                "amount", result.amount());
        data.put("processed", result.processed());
        data.put("paymentId", result.paymentId());
        if (result.paymentUrl() != null) {
            data.put("paymentUrl", result.paymentUrl());
        }
        return ApiResponse.ok(data);
    }

    /** DS-RUN-06：购买/续费成功后刷新同一个 session，不用重新登录就能看到会员价。 */
    private void refreshMembershipSession(HttpSession session, Member member) {
        session.setAttribute(SessionGuard.MEMBER_STATUS, member.getMembershipStatus());
        session.setAttribute(SessionGuard.MEMBER_EXPIRY,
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
