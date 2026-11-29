package com.resort.shared;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guest / Member / Payment 三个 Repository 的组件测试（测试指南 §3 分工表、阶段 2）。
 * 用 @JdbcTest + H2(MySQL mode)，只跑 schema 不灌 seed，每个用例自建最小数据并在方法后回滚。
 *
 * 覆盖：DS-DATA-01（对象可持久化）、DS-DATA-03（member email 唯一）、
 * DS-DATA-05（payment 的 booking/member owner 恰置其一）、DS-DATA-08（密码 BCrypt 落库）。
 */
@JdbcTest
@ActiveProfiles("test")
@Import({GuestRepository.class, MemberRepository.class, PaymentRepository.class})
@Sql(scripts = "classpath:db/schema.sql")
@Transactional
class MemberRepositoryTest {

    private static final String EMAIL = "repo-test@example.com";
    private static final String RAW_PASSWORD = "Member@123";

    @Autowired
    private GuestRepository guestRepository;
    @Autowired
    private MemberRepository memberRepository;
    @Autowired
    private PaymentRepository paymentRepository;
    @Autowired
    private JdbcTemplate jdbc;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void cleanMemberAndGuest() {
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM member");
        jdbc.update("DELETE FROM guest");
    }

    // ------------------------------------------------------------------ DS-DATA-01 持久化

    @Test
    @DisplayName("DS-DATA-01：Guest 与 Member 同主键落库，可按 id / email 读回")
    void guestAndMemberRoundTrip() {
        int guestId = insertMember();

        Optional<Member> byId = memberRepository.findById(guestId);
        Optional<Member> byEmail = memberRepository.findByEmail(EMAIL);

        assertTrue(byId.isPresent());
        assertTrue(byEmail.isPresent());
        assertEquals(EMAIL, byEmail.get().getEmail());
        assertEquals(Member.STATUS_NONE, byEmail.get().getMembershipStatus());
        assertEquals(guestId, byEmail.get().getGuestId(), "member 主键必须等于 guest 主键");
        assertTrue(memberRepository.existsByEmail(EMAIL));
    }

    // ------------------------------------------------------------------ DS-DATA-03 唯一键

    @Test
    @DisplayName("DS-DATA-03：member.email 唯一，重复插入被数据库拒绝")
    void duplicateEmailIsRejectedByUniqueKey() {
        insertMember();

        Member duplicate = new Member(999, EMAIL, encoder.encode(RAW_PASSWORD), 0, Member.STATUS_NONE, null);
        assertThrows(DuplicateKeyException.class, () -> memberRepository.insert(duplicate));
    }

    // ------------------------------------------------------------------ DS-DATA-08 密码

    @Test
    @DisplayName("DS-DATA-08：库里只有 BCrypt 哈希，能 matches 且不等于明文")
    void passwordIsStoredAsBcrypt() {
        int guestId = insertMember();

        String stored = memberRepository.findById(guestId).orElseThrow().getPasswordHash();

        assertTrue(stored.startsWith("$2"), "应为 BCrypt 哈希，实际：" + stored);
        assertNotEquals(RAW_PASSWORD, stored);
        assertTrue(encoder.matches(RAW_PASSWORD, stored));
        assertTrue(!stored.contains(RAW_PASSWORD), "哈希里不应出现明文片段");
    }

    // ------------------------------------------------------------------ FR-09 登录状态

    @Test
    @DisplayName("FR-09：失败计数可累加，重置密码时一并清零")
    void loginStateAndPasswordCanBeUpdated() {
        int guestId = insertMember();

        memberRepository.updateLoginState(guestId, 5);
        assertEquals(5, memberRepository.findById(guestId).orElseThrow().getFailedLogins());

        String newHash = encoder.encode("Temp12345");
        memberRepository.updatePassword(guestId, newHash);

        Member reloaded = memberRepository.findById(guestId).orElseThrow();
        assertEquals(0, reloaded.getFailedLogins(), "重置密码要把失败计数清零");
        assertTrue(encoder.matches("Temp12345", reloaded.getPasswordHash()));
    }

    // ------------------------------------------------------------------ FR-10 / FR-14 会员期

    @Test
    @DisplayName("FR-10：activate 把状态置 ACTIVE 并写入到期日")
    void activateSetsActiveAndExpiry() {
        int guestId = insertMember();
        LocalDate expiry = LocalDate.of(2027, 11, 29);

        memberRepository.activate(guestId, expiry);

        Member reloaded = memberRepository.findById(guestId).orElseThrow();
        assertEquals(Member.STATUS_ACTIVE, reloaded.getMembershipStatus());
        assertEquals(expiry, reloaded.getExpiryDate());
    }

    @Test
    @DisplayName("FR-15：renew 只改到期日，过期会员也会被重新置为 ACTIVE")
    void renewUpdatesExpiryAndReactivatesExpiredMember() {
        int guestId = insertMember();
        jdbc.update("UPDATE member SET membership_status = ?, expiry_date = ? WHERE guest_id = ?",
                Member.STATUS_EXPIRED, java.sql.Date.valueOf(LocalDate.of(2026, 1, 1)), guestId);
        LocalDate newExpiry = LocalDate.of(2027, 2, 1);

        memberRepository.renew(guestId, newExpiry);

        Member reloaded = memberRepository.findById(guestId).orElseThrow();
        assertEquals(newExpiry, reloaded.getExpiryDate());
        assertEquals(Member.STATUS_ACTIVE, reloaded.getMembershipStatus());
    }

    // ------------------------------------------------------------------ DS-DATA-05 owner check

    @Test
    @DisplayName("DS-DATA-05：会员费付款行 member_id 有值、booking_id 为 NULL，退款可按 payment 汇总")
    void memberPaymentRowHonoursOwnerCheck() {
        int guestId = insertMember();
        int paymentId = paymentRepository.nextPaymentId();

        paymentRepository.insertPendingMemberPayment(paymentId, guestId, 100, "Alipay");

        PaymentRepository.PaymentRecord record = paymentRepository.findById(paymentId).orElseThrow();
        assertEquals(Integer.valueOf(guestId), record.memberId());
        assertEquals(null, record.bookingId());
        assertTrue(!record.processed(), "刚插入应为未处理");

        paymentRepository.markProcessed(paymentId);
        assertTrue(paymentRepository.findById(paymentId).orElseThrow().processed());

        int refundId = paymentRepository.nextRefundId();
        paymentRepository.insertRefund(refundId, paymentId, 20, "部分退款", LocalDate.of(2026, 11, 29));
        assertEquals(20, paymentRepository.totalRefunded(paymentId));
    }

    @Test
    @DisplayName("DS-DATA-05：booking_id 与 member_id 同时为空时被 CHECK 约束拒绝")
    void paymentWithNoOwnerIsRejected() {
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) "
                        + "VALUES (?, NULL, NULL, ?, ?, 0)", 900, 99, "Alipay"));
    }

    // ------------------------------------------------------------------ 辅助

    /** 建一条 guest + member，返回分配到的 guest_id。 */
    private int insertMember() {
        Guest guest = new Guest(0, "王舒仪", "ID-2024141520286", "13800000001", EMAIL);
        guestRepository.insert(guest);
        memberRepository.insert(new Member(guest.getGuestId(), EMAIL,
                encoder.encode(RAW_PASSWORD), 0, Member.STATUS_NONE, null));
        return guest.getGuestId();
    }
}
