package com.resort.member;

import com.resort.adapter.StubMailSender;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.Member;
import com.resort.shared.PriceCalculator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TC-MEM + TC-PRICE 的会员部分（DEV_PLAN §7）。
 * 每个用例跑在事务里，结束回滚，所以共用 seed 数据不会互相污染。
 *
 * 覆盖需求：FR-08 注册、FR-09 登录、FR-10 购买会员、FR-14 过期、FR-15 续费、NFR-03 密码哈希。
 */
@SpringBootTest
@Transactional
class MemberServiceTest {

    private static final int SEED_MEMBER = 1;
    private static final String SEED_EMAIL = "rose@example.com";
    private static final String SEED_PASSWORD = "Member@123";

    @Autowired
    private MemberService memberService;

    @Autowired
    private MemberAccountRepository repository;

    @Autowired
    private StubMailSender mailSender;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clearMailbox() {
        mailSender.clear();
    }

    // ---------- FR-08 注册 ----------

    @Test
    @DisplayName("TC-MEM-01 正常注册：guest 与 member 两行都写入，密码存 BCrypt 哈希并发出确认邮件")
    void registerCreatesGuestAndMemberWithHashedPassword() {
        Guest guest = new Guest(0, "何淼", "ID-2023141520183", "13800000003", "newbie@example.com");

        Member member = memberService.register("newbie@example.com", "Secret@123", guest);

        assertTrue(member.getGuestId() > 0);
        assertTrue(member.getPasswordHash().startsWith("$2"), "应为 BCrypt 哈希");
        assertNotEquals("Secret@123", member.getPasswordHash(), "不能存明文");
        assertEquals(Member.STATUS_NONE, member.getMembershipStatus(), "新注册还没开通会员");

        Integer guests = jdbc.queryForObject("SELECT COUNT(*) FROM guest WHERE guest_id = ?", Integer.class,
                member.getGuestId());
        assertEquals(1, guests, "guest 表应有对应行（身份信息）");

        Integer members = jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE guest_id = ?", Integer.class,
                member.getGuestId());
        assertEquals(1, members, "member 表应有对应行（登录凭据）");

        assertTrue(mailSender.sent().stream().anyMatch(m -> "newbie@example.com".equals(m.to())),
                "注册确认信应发到这个邮箱");
    }

    @Test
    @DisplayName("TC-MEM-02 重复邮箱（大小写不同也算）返回 DUPLICATE_EMAIL")
    void registerRejectsDuplicateEmail() {
        Guest guest = new Guest(0, "何淼", "ID-2023141520183", "13800000003", "dup@example.com");
        memberService.register("dup@example.com", "Secret@123", guest);

        ApiException ex = assertThrows(ApiException.class,
                () -> memberService.register("DUP@Example.com", "Secret@123", guest));
        assertEquals(ErrorCode.DUPLICATE_EMAIL, ex.getCode());
    }

    @Test
    @DisplayName("TC-MEM-03 密码不足 8 位返回 VALIDATION_ERROR")
    void registerRejectsShortPassword() {
        Guest guest = new Guest(0, "何淼", "ID-2023141520183", "13800000003", "short@example.com");
        ApiException ex = assertThrows(ApiException.class,
                () -> memberService.register("short@example.com", "1234567", guest));
        assertEquals(ErrorCode.VALIDATION_ERROR, ex.getCode());
    }

    // ---------- FR-09 登录 ----------

    @Test
    @DisplayName("TC-MEM-04 正确密码登录成功，失败次数清零")
    void loginSucceedsWithCorrectPassword() {
        LoginResult result = memberService.login(SEED_EMAIL, SEED_PASSWORD);

        assertEquals(SEED_MEMBER, result.member().getGuestId());
        assertFalse(result.resetOffered());
        assertEquals(0, repository.findById(SEED_MEMBER).orElseThrow().getFailedLogins());
    }

    @Test
    @DisplayName("TC-MEM-05 错密码累加失败次数，第 5 次的消息里带恢复动作")
    void wrongPasswordIncrementsFailedLoginsAndSuggestsResetAtFifth() {
        for (int i = 1; i <= 5; i++) {
            final int attempt = i;
            ApiException ex = assertThrows(ApiException.class,
                    () -> memberService.login(SEED_EMAIL, "wrong-password"));
            assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getCode());
            assertEquals(attempt, repository.findById(SEED_MEMBER).orElseThrow().getFailedLogins(),
                    "第 " + attempt + " 次失败后失败次数应为 " + attempt);

            if (attempt >= MemberService.RESET_HINT_AFTER) {
                assertTrue(ex.getMessage().contains("重置"),
                        "第 5 次起消息要给出恢复动作，实际：" + ex.getMessage());
            }
        }
        // 「不锁账户」：正确密码仍然能登录
        LoginResult result = memberService.login(SEED_EMAIL, SEED_PASSWORD);
        assertEquals(SEED_MEMBER, result.member().getGuestId());
        assertTrue(result.resetOffered(), "带着 5 次失败登录成功，应提示可以重置密码");
        assertEquals(0, repository.findById(SEED_MEMBER).orElseThrow().getFailedLogins(), "登录成功要清零");
    }

    @Test
    @DisplayName("TC-MEM-06 不存在的邮箱同样是 INVALID_CREDENTIALS（不泄露账号是否存在）")
    void unknownEmailIsRejectedWithSameCode() {
        ApiException ex = assertThrows(ApiException.class,
                () -> memberService.login("nobody@example.com", "Whatever@123"));
        assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getCode());
    }

    /**
     * 这条用例故意跑在事务外：登录失败要先写 failed_logins 再抛异常，
     * 如果 login 上有 @Transactional，计数会被异常一起回滚——而在测试事务里读不出来这个差别。
     * 用一次性账号，finally 里删干净。
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("TC-MEM-05b 失败次数真的落库（事务外验证，防止回滚掉计数）")
    void failedLoginsAreReallyCommitted() {
        final int tempId = 9998;
        final String tempEmail = "tmp-login-check@example.com";
        String hash = new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("Whatever@123");
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                tempId, "临时", "ID-TMP", "13900000000", tempEmail);
        jdbc.update("INSERT INTO member (guest_id, email, password_hash, failed_logins, membership_status, expiry_date) "
                        + "VALUES (?, ?, ?, 0, ?, NULL)",
                tempId, tempEmail, hash, Member.STATUS_NONE);
        try {
            for (int i = 1; i <= 5; i++) {
                final int attempt = i;
                ApiException ex = assertThrows(ApiException.class,
                        () -> memberService.login(tempEmail, "wrong"));
                if (attempt >= MemberService.RESET_HINT_AFTER) {
                    assertTrue(ex.getMessage().contains("重置"), "第 5 次起应提示可以重置密码");
                }
            }
            Integer persisted = jdbc.queryForObject(
                    "SELECT failed_logins FROM member WHERE guest_id = ?", Integer.class, tempId);
            assertEquals(5, persisted, "失败次数必须真的写进库，不能被异常回滚");
        } finally {
            jdbc.update("DELETE FROM member WHERE guest_id = ?", tempId);
            jdbc.update("DELETE FROM guest WHERE guest_id = ?", tempId);
        }
    }

    // ---------- FR-09 重置密码 ----------

    @Test
    @DisplayName("TC-MEM-07 重置密码：邮件里的临时密码可登录，旧密码失效")
    void temporaryPasswordCanLogin() {
        assertTrue(memberService.requestPasswordReset(SEED_EMAIL));

        StubMailSender.Sent mail = mailSender.last();
        assertNotNull(mail);
        assertEquals(SEED_EMAIL, mail.to());

        Matcher matcher = Pattern.compile("临时密码是\\s*(\\S{8})").matcher(mail.body());
        assertTrue(matcher.find(), "邮件正文里应有 8 位临时密码，实际：" + mail.body());
        String temporary = matcher.group(1);

        LoginResult result = memberService.login(SEED_EMAIL, temporary);
        assertEquals(SEED_MEMBER, result.member().getGuestId());

        assertThrows(ApiException.class, () -> memberService.login(SEED_EMAIL, SEED_PASSWORD),
                "旧密码应已失效");
    }

    @Test
    @DisplayName("TC-MEM-08 给未注册的邮箱重置密码返回 MEMBER_NOT_FOUND")
    void resetForUnknownEmailIsRejected() {
        ApiException ex = assertThrows(ApiException.class,
                () -> memberService.requestPasswordReset("nobody@example.com"));
        assertEquals(ErrorCode.MEMBER_NOT_FOUND, ex.getCode());
    }

    // ---------- FR-14 / FR-15 会员有效期 ----------

    @Test
    @DisplayName("TC-PRICE-08 过期边界：到期当天仍享会员价，次日按原价")
    void memberIsActiveUntilExpiryDayInclusive() {
        Member member = new Member(SEED_MEMBER, SEED_EMAIL, "hash", 0,
                Member.STATUS_ACTIVE, LocalDate.of(2027, 1, 1));

        assertTrue(member.isActiveOn(LocalDate.of(2027, 1, 1)), "到期当天仍有效");
        assertFalse(member.isActiveOn(LocalDate.of(2027, 1, 2)), "次日起失效");

        PriceCalculator calculator = new PriceCalculator();
        assertEquals(720, calculator.quote(800, member.isActiveOn(LocalDate.of(2027, 1, 1))));
        assertEquals(800, calculator.quote(800, member.isActiveOn(LocalDate.of(2027, 1, 2))));
    }

    @Test
    @DisplayName("TC-MEM-09 提前续费保留剩余天数：新到期日 = 原到期日 + 30 天")
    void renewKeepsRemainingDays() {
        LocalDate futureExpiry = LocalDate.now().plusDays(100);
        repository.updateMembership(SEED_MEMBER, Member.STATUS_ACTIVE, futureExpiry);

        Member renewed = memberService.renew(SEED_MEMBER, "Alipay", 99);

        assertEquals(futureExpiry.plusDays(MemberService.RENEW_DAYS), renewed.getExpiryDate());
        assertEquals(Member.STATUS_ACTIVE, renewed.getMembershipStatus());
    }

    @Test
    @DisplayName("TC-MEM-10 已过期再买会员：从今天起算，不从过去的到期日往后延")
    void buyingAfterExpiryStartsFromToday() {
        repository.updateMembership(SEED_MEMBER, Member.STATUS_EXPIRED, LocalDate.now().minusDays(10));

        Member bought = memberService.buyMembership(SEED_MEMBER, "Alipay", 99);

        assertEquals(LocalDate.now().plusDays(MemberService.MEMBERSHIP_DAYS), bought.getExpiryDate());
    }

    // ---------- FR-10 会员费走 Q6 ----------

    @Test
    @DisplayName("TC-PAY-11 会员费校验：非 Alipay 被拒，金额不符被拒，通过后写 payment 行")
    void membershipFeeIsValidatedByQ6() {
        ApiException wrongMethod = assertThrows(ApiException.class,
                () -> memberService.buyMembership(SEED_MEMBER, "Wechat", 99));
        assertEquals(ErrorCode.INVALID_PAYMENT_METHOD, wrongMethod.getCode());

        ApiException wrongAmount = assertThrows(ApiException.class,
                () -> memberService.buyMembership(SEED_MEMBER, "Alipay", 100));
        assertEquals(ErrorCode.AMOUNT_MISMATCH, wrongAmount.getCode());

        assertEquals(0, countMembershipPayments(), "校验失败不应留下付款记录");

        memberService.buyMembership(SEED_MEMBER, "Alipay", 99);
        assertEquals(1, countMembershipPayments(), "校验通过后应写一条 is_processed=1 的会员费记录");
    }

    @Test
    @DisplayName("TC-MEM-12 给不存在的会员买会员返回 MEMBER_NOT_FOUND")
    void membershipForUnknownMemberIsRejected() {
        ApiException ex = assertThrows(ApiException.class,
                () -> memberService.buyMembership(9999, "Alipay", 99));
        assertEquals(ErrorCode.MEMBER_NOT_FOUND, ex.getCode());
    }

    private int countMembershipPayments() {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE member_id = ? AND is_processed = 1",
                Integer.class, SEED_MEMBER);
        return n == null ? 0 : n;
    }
}
