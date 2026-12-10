package com.resort.web;

import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import jakarta.servlet.http.HttpSession;

/**
 * 登录状态统一用服务端 HttpSession（浏览器自动带 JSESSIONID cookie），会员和管理员都一样。
 * 会员登录后 session 里有 memberId；管理员登录后 session 里有 role=STAFF。
 */
public final class SessionGuard {

    public static final String ACCOUNT_ID = "accountId";
    public static final String MEMBER_ID = "memberId";
    public static final String ROLE = "role";
    public static final String STAFF = "STAFF";
    /**
     * 会员状态与到期日在 session 里的键（DS-RUN-06 / FR-10：购买或续费成功后当前 session
     * 立刻反映 ACTIVE，不用重新登录就能看到会员价）。
     */
    public static final String MEMBER_STATUS = "memberStatus";
    public static final String MEMBER_EXPIRY = "memberExpiry";

    private SessionGuard() {
    }

    /** 只能操作自己的会员账号：没登录或 id 不是自己，返回 NOT_LOGGED_IN。 */
    public static void requireMember(HttpSession session, int memberId) {
        Object loggedIn = session.getAttribute(MEMBER_ID);
        if (!(loggedIn instanceof Integer) || (Integer) loggedIn != memberId) {
            throw new ApiException(ErrorCode.NOT_LOGGED_IN);
        }
    }

    public static int requireAccount(HttpSession session) {
        if (session.getAttribute(ACCOUNT_ID) instanceof Integer id) return id;
        throw new ApiException(ErrorCode.NOT_LOGGED_IN);
    }

    public static void requireStaff(HttpSession session) {
        if (!STAFF.equals(session.getAttribute(ROLE))) {
            throw new ApiException(ErrorCode.NOT_STAFF);
        }
    }

    /** 可选的会员身份：搜房 / 下单允许匿名（会员价按这个返回值决定），没登录时返回 null。 */
    public static Integer optionalMemberId(HttpSession session) {
        Object loggedIn = session.getAttribute(MEMBER_ID);
        return loggedIn instanceof Integer ? (Integer) loggedIn : null;
    }
}
