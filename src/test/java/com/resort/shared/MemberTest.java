package com.resort.shared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Member 领域规则的单元测试（测试指南 §3 分工表、阶段 1）。
 * 纯对象，不启动 Spring，也不依赖真实当前时间。
 *
 * 覆盖：FR-09（失败计数与第 5 次提示）、FR-14（到期日边界）、FR-15（提前续费保留剩余天数）。
 */
class MemberTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    private Member member(LocalDate expiry) {
        return new Member(1, "rose@example.com", "$2a$10$hash", 0, Member.STATUS_ACTIVE, expiry);
    }

    // ------------------------------------------------------------------ FR-14 到期边界

    @Test
    @DisplayName("FR-14：到期日当天仍然有效，次日起失效")
    void activeOnExpiryDayOnly() {
        Member member = member(LocalDate.of(2027, 11, 18));

        assertTrue(member.isActiveOn(LocalDate.of(2027, 11, 17)), "到期前一天有效");
        assertTrue(member.isActiveOn(LocalDate.of(2027, 11, 18)), "到期当天仍有效");
        assertFalse(member.isActiveOn(LocalDate.of(2027, 11, 19)), "次日起失效");
    }

    @Test
    @DisplayName("FR-14：从未开通会员（expiry 为 null）时任何日期都不打折")
    void neverActivatedIsNeverActive() {
        assertFalse(member(null).isActiveOn(TODAY));
    }

    // ------------------------------------------------------------------ FR-15 续费算术

    @Test
    @DisplayName("FR-15：提前续费从原到期日往后延，保留剩余天数")
    void renewFromKeepsRemainingDays() {
        Member member = member(TODAY.plusDays(100));

        assertEquals(TODAY.plusDays(130), member.renewFrom(TODAY, 30));
    }

    @Test
    @DisplayName("FR-14：已过期后续费从今天起算，不从过去的到期日往后延")
    void renewFromExpiredStartsFromToday() {
        Member member = member(TODAY.minusDays(50));

        assertEquals(TODAY.plusDays(30), member.renewFrom(TODAY, 30));
    }

    @Test
    @DisplayName("FR-15：到期日当天续费仍算「未过期」，从原到期日往后延")
    void renewOnExpiryDayCountsAsNotExpired() {
        Member member = member(TODAY);

        assertEquals(TODAY.plusDays(30), member.renewFrom(TODAY, 30));
    }

    @Test
    @DisplayName("FR-15：续费天数为 0 或负数时拒绝")
    void renewWithNonPositiveDaysIsRejected() {
        Member member = member(TODAY.plusDays(10));

        assertThrows(IllegalArgumentException.class, () -> member.renewFrom(TODAY, 0));
        assertThrows(IllegalArgumentException.class, () -> member.renewFrom(TODAY, -1));
    }

    // ------------------------------------------------------------------ FR-09 登录失败

    @Test
    @DisplayName("FR-09：失败一次计数 +1，第 5 次起才提示重置（第 4 次不提示）")
    void resetIsOfferedFromFifthFailureOnly() {
        Member member = member(null);

        for (int i = 1; i <= 4; i++) {
            assertEquals(i, member.recordLoginFailure());
            assertFalse(member.isResetOffered(), "第 " + i + " 次不应提示重置");
        }

        assertEquals(Member.RESET_HINT_AFTER, member.recordLoginFailure());
        assertTrue(member.isResetOffered(), "第 5 次起应提示重置");
        assertEquals(Member.RESET_HINT_AFTER + 1, member.recordLoginFailure(), "第 6 次继续累加");
        assertTrue(member.isResetOffered());
    }

    @Test
    @DisplayName("FR-09：登录成功后失败计数清零，不再提示重置")
    void clearLoginFailuresResetsCounter() {
        Member member = member(null);
        for (int i = 0; i < Member.RESET_HINT_AFTER; i++) {
            member.recordLoginFailure();
        }
        assertTrue(member.isResetOffered());

        member.clearLoginFailures();

        assertEquals(0, member.getFailedLogins());
        assertFalse(member.isResetOffered());
    }
}
