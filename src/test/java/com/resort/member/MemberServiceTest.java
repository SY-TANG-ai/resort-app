package com.resort.member;

import com.resort.adapter.MailSender;
import com.resort.adapter.PaymentGateway;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.GuestRepository;
import com.resort.shared.Member;
import com.resort.shared.MemberRepository;
import com.resort.shared.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Member 域 Service 层单元测试（测试指南 §3 / 阶段 3）。
 * Repository / Gateway / MailSender 全部用 Mockito 替代，时间用固定 Clock，
 * 这样每条断言只落在一个业务规则上，不受数据库和真实时钟影响。
 *
 * 覆盖：FR-08、FR-09、FR-10、FR-14、FR-15、NFR-03、DS-COMP-04。
 */
@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    /** 固定「今天」= 2026-11-29 10:00 Asia/Shanghai。 */
    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    private static final int MEMBER_ID = 1;
    private static final String EMAIL = "rose@example.com";
    private static final String RAW_PASSWORD = "Member@123";

    @Mock
    private MemberRepository memberRepository;
    @Mock
    private GuestRepository guestRepository;
    @Mock
    private PaymentRepository paymentRepository;
    @Mock
    private PaymentGateway paymentGateway;
    @Mock
    private MailSender mailSender;

    private MemberService service;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @BeforeEach
    void setUp() {
        service = new MemberService(memberRepository, guestRepository, paymentRepository,
                paymentGateway, mailSender, FIXED_CLOCK);
    }

    // ------------------------------------------------------------------ FR-08 注册

    @Test
    @DisplayName("FR-08：注册在同一事务里写 Guest 与 Member，密码存 BCrypt 并发出确认邮件")
    void registerWritesGuestAndMemberAndSendsConfirmation() {
        when(memberRepository.existsByEmail(EMAIL)).thenReturn(false);
        doAnswer(invocation -> {
            Guest guest = invocation.getArgument(0);
            guest.setGuestId(7);
            return null;
        }).when(guestRepository).insert(any(Guest.class));

        Member member = service.register(new MemberDtos.RegisterRequest(
                EMAIL, RAW_PASSWORD, "王舒仪", "ID-2024141520286", "13800000001"));

        ArgumentCaptor<Member> inserted = ArgumentCaptor.forClass(Member.class);
        verify(memberRepository).insert(inserted.capture());
        assertEquals(7, inserted.getValue().getGuestId(), "member 复用 guest 分配的主键");
        assertTrue(inserted.getValue().getPasswordHash().startsWith("$2"), "必须是 BCrypt 哈希");
        assertNotEquals(RAW_PASSWORD, inserted.getValue().getPasswordHash(), "不能存明文");
        assertEquals(Member.STATUS_NONE, member.getMembershipStatus(), "注册后还没开通会员");

        verify(mailSender).send(eq(EMAIL), anyString(), anyString());
    }

    @Test
    @DisplayName("FR-08：邮箱已存在时拒绝注册，且不写 guest 行")
    void registerRejectsDuplicateEmail() {
        when(memberRepository.existsByEmail(EMAIL)).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class, () -> service.register(
                new MemberDtos.RegisterRequest(EMAIL, RAW_PASSWORD, "王舒仪", "ID-1", "13800000001")));

        assertEquals(ErrorCode.DUPLICATE_EMAIL, ex.getCode());
        verifyNoInteractions(guestRepository);
    }

    // ------------------------------------------------------------------ FR-09 登录

    @Test
    @DisplayName("FR-09：登录成功返回会员 ID 和有效状态，并把失败计数清零")
    void loginSucceedsAndClearsFailures() {
        Member stored = member(Member.STATUS_ACTIVE, TODAY.plusDays(30));
        stored.setFailedLogins(2);
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(stored));

        LoginResult result = service.login(new MemberDtos.LoginRequest(EMAIL, RAW_PASSWORD));

        assertEquals(MEMBER_ID, result.memberId());
        assertTrue(result.active());
        assertFalse(result.resetOffered());
        verify(memberRepository).updateLoginState(MEMBER_ID, 0);
    }

    @Test
    @DisplayName("FR-09：密码错一次失败数 +1 并写库；第 5 次的消息里带恢复动作")
    void wrongPasswordIncrementsFailuresAndHintsResetAtFifth() {
        Member stored = member(Member.STATUS_ACTIVE, TODAY.plusDays(30));
        stored.setFailedLogins(Member.RESET_HINT_AFTER - 1);
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(stored));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.login(new MemberDtos.LoginRequest(EMAIL, "wrong-password")));

        assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getCode());
        verify(memberRepository).updateLoginState(MEMBER_ID, Member.RESET_HINT_AFTER);
        assertTrue(ex.getMessage().contains("重置"), "第 5 次起要给出恢复动作：" + ex.getMessage());
    }

    @Test
    @DisplayName("FR-09：第 4 次失败不提示重置（边界）")
    void fourthFailureDoesNotHintReset() {
        Member stored = member(Member.STATUS_ACTIVE, TODAY.plusDays(30));
        stored.setFailedLogins(2);
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(stored));

        ApiException ex = assertThrows(ApiException.class,
                () -> service.login(new MemberDtos.LoginRequest(EMAIL, "wrong-password")));

        assertFalse(ex.getMessage().contains("重置"), "第 3 次失败不应提示重置：" + ex.getMessage());
    }

    @Test
    @DisplayName("FR-09：不存在的邮箱与错密码返回同一个错误码，不泄露账号是否存在")
    void unknownEmailUsesSameErrorCode() {
        when(memberRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
                () -> service.login(new MemberDtos.LoginRequest("nobody@example.com", RAW_PASSWORD)));

        assertEquals(ErrorCode.INVALID_CREDENTIALS, ex.getCode());
        verify(memberRepository, never()).updateLoginState(anyInt(), anyInt());
    }

    // ------------------------------------------------------------------ FR-09 重置

    @Test
    @DisplayName("FR-09：重置密码生成 8 位临时密码，只存哈希，并用邮件发出明文")
    void passwordResetGeneratesTemporaryPasswordAndMailsIt() {
        when(memberRepository.findByEmail(EMAIL)).thenReturn(Optional.of(
                member(Member.STATUS_ACTIVE, TODAY.plusDays(30))));
        when(mailSender.send(eq(EMAIL), anyString(), anyString())).thenReturn(true);

        assertTrue(service.requestPasswordReset(new MemberDtos.PasswordResetRequest(EMAIL)));

        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(memberRepository).updatePassword(eq(MEMBER_ID), hash.capture());
        assertTrue(hash.getValue().startsWith("$2"), "库里必须是 BCrypt 哈希");

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mailSender).send(eq(EMAIL), anyString(), body.capture());
        assertTrue(body.getValue().matches(".*[A-Za-z0-9]{8}.*"), "邮件正文要含 8 位临时密码");
        assertFalse(body.getValue().contains(hash.getValue()), "正文里不能出现哈希");
    }

    @Test
    @DisplayName("FR-09：给未注册的邮箱重置密码返回 MEMBER_NOT_FOUND")
    void passwordResetForUnknownEmailIsRejected() {
        when(memberRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.requestPasswordReset(
                new MemberDtos.PasswordResetRequest("nobody@example.com")));

        assertEquals(ErrorCode.MEMBER_NOT_FOUND, ex.getCode());
    }

    // ------------------------------------------------------------------ FR-10 购买

    @Test
    @DisplayName("FR-10：购买会员走完整支付链（Q6 校验→pending→网关→查询→置已付→激活）")
    void buyMembershipRunsWholePaymentChain() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_NONE, null)));
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 100, "Alipay")).thenReturn(5);
        when(paymentGateway.query(5)).thenReturn(Map.of("processed", true));

        Member member = service.buyMembership(MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR")).member();

        verify(paymentRepository).insertPendingMemberPayment(MEMBER_ID, 100, "Alipay");
        verify(paymentGateway).pay(any());
        verify(paymentGateway).query(5);
        verify(paymentRepository).markProcessed(5);
        verify(memberRepository).activate(MEMBER_ID, TODAY.plusDays(MembershipPlan.YEAR.days()));
        assertEquals(TODAY.plusDays(MembershipPlan.YEAR.days()), member.getExpiryDate());
        assertEquals(Member.STATUS_ACTIVE, member.getMembershipStatus());
    }

    @Test
    @DisplayName("FR-03：非 Alipay 方式被拒，且不留下 pending 付款行")
    void buyMembershipRejectsNonAlipayMethod() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_NONE, null)));

        ApiException ex = assertThrows(ApiException.class, () -> service.buyMembership(
                MEMBER_ID, new MemberDtos.MembershipRequest("Wechat", 100.0, "YEAR")));

        assertEquals(ErrorCode.INVALID_PAYMENT_METHOD, ex.getCode());
        verify(paymentRepository, never()).insertPendingMemberPayment(anyInt(), anyInt(), anyString());
        verify(paymentGateway, never()).pay(any());
    }

    @Test
    @DisplayName("FR-13 / NFR-01：金额与应付额不符被拒，且不调用网关")
    void buyMembershipRejectsWrongAmount() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_NONE, null)));

        ApiException ex = assertThrows(ApiException.class, () -> service.buyMembership(
                MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 999.0, "YEAR")));

        assertEquals(ErrorCode.AMOUNT_MISMATCH, ex.getCode());
        verify(paymentGateway, never()).pay(any());
        verify(paymentRepository, never()).markProcessed(anyInt());
    }

    @Test
    @DisplayName("FR-10：给不存在的会员买会员返回 MEMBER_NOT_FOUND")
    void buyMembershipForUnknownMemberIsRejected() {
        when(memberRepository.findById(9999)).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> service.buyMembership(
                9999, new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR")));

        assertEquals(ErrorCode.MEMBER_NOT_FOUND, ex.getCode());
    }

    // ------------------------------------------------------------------ FR-14 / FR-15 续费

    @Test
    @DisplayName("FR-15：提前续费从原到期日往后延，剩余天数不丢")
    void renewKeepsRemainingDays() {
        LocalDate futureExpiry = TODAY.plusDays(100);
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_ACTIVE, futureExpiry)));
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 100, "Alipay")).thenReturn(6);
        when(paymentGateway.query(6)).thenReturn(Map.of("processed", true));

        Member renewed = service.renew(MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR")).member();

        verify(memberRepository).renew(MEMBER_ID, futureExpiry.plusDays(MembershipPlan.YEAR.days()));
        assertEquals(futureExpiry.plusDays(MembershipPlan.YEAR.days()), renewed.getExpiryDate());
    }

    @Test
    @DisplayName("FR-14：已过期再续费从今天起算，不从过去的到期日往后延")
    void renewAfterExpiryStartsFromToday() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_EXPIRED, TODAY.minusDays(10))));
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 100, "Alipay")).thenReturn(6);
        when(paymentGateway.query(6)).thenReturn(Map.of("processed", true));

        Member renewed = service.renew(MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR")).member();

        verify(memberRepository).renew(MEMBER_ID, TODAY.plusDays(MembershipPlan.YEAR.days()));
        assertEquals(TODAY.plusDays(MembershipPlan.YEAR.days()), renewed.getExpiryDate());
    }

    // ------------------------------------------------------------------ 双档位（MONTH / YEAR）

    @Test
    @DisplayName("FR-10：月卡档位开通，到期日 = 今天 + 30 天")
    void buyMonthlyPlanAddsThirtyDays() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member(Member.STATUS_NONE, null)));
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 10, "Alipay")).thenReturn(7);
        when(paymentGateway.query(7)).thenReturn(Map.of("processed", true));

        Member bought = service.buyMembership(MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 10.0, "MONTH")).member();

        verify(memberRepository).activate(MEMBER_ID, TODAY.plusDays(MembershipPlan.MONTH.days()));
        assertEquals(TODAY.plusDays(30), bought.getExpiryDate());
    }

    @Test
    @DisplayName("FR-15：月卡档位续费加 30 天，且保留剩余天数")
    void renewMonthlyPlanKeepsRemainingDays() {
        LocalDate future = TODAY.plusDays(10);
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member(Member.STATUS_ACTIVE, future)));
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 10, "Alipay")).thenReturn(8);
        when(paymentGateway.query(8)).thenReturn(Map.of("processed", true));

        Member renewed = service.renew(MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 10.0, "MONTH")).member();

        assertEquals(future.plusDays(30), renewed.getExpiryDate());
    }

    @Test
    @DisplayName("契约 §4.1 C-04：已有效会员不能再「购买」，返回 ALREADY_MEMBER 且不产生支付")
    void buyWhileActiveIsRejectedAsAlreadyMember() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_ACTIVE, TODAY.plusDays(50))));

        ApiException ex = assertThrows(ApiException.class, () -> service.buyMembership(
                MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 10.0, "MONTH")));

        assertEquals(ErrorCode.ALREADY_MEMBER, ex.getCode());
        verify(paymentRepository, never()).insertPendingMemberPayment(anyInt(), anyInt(), anyString());
        verify(paymentGateway, never()).pay(any());
    }

    @Test
    @DisplayName("契约 §4.1 C-05：从未开通的会员不能「续费」，返回 NOT_MEMBER 且不产生支付")
    void renewBeforeEverMemberIsRejectedAsNotMember() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(
                member(Member.STATUS_NONE, null)));

        ApiException ex = assertThrows(ApiException.class, () -> service.renew(
                MEMBER_ID, new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR")));

        assertEquals(ErrorCode.NOT_MEMBER, ex.getCode());
        verify(paymentRepository, never()).insertPendingMemberPayment(anyInt(), anyInt(), anyString());
        verify(paymentGateway, never()).pay(any());
    }

    @Test
    @DisplayName("契约 §1.4：非法档位字面量被拒绝")
    void unknownPlanIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> MembershipPlan.from("WEEK"));
        assertThrows(IllegalArgumentException.class, () -> MembershipPlan.from("month"));
        assertEquals(30, MembershipPlan.MONTH.days());
        assertEquals(365, MembershipPlan.YEAR.days());
    }

    // ------------------------------------------------------------------ 辅助

    private Member member(String status, LocalDate expiry) {
        return new Member(MEMBER_ID, EMAIL, encoder.encode(RAW_PASSWORD), 0, status, expiry);
    }

    // ------------------------------------------------------------------ 异步支付（真实支付宝）

    @Test
    @DisplayName("沙箱：网关只返回二维码时不开通会员，返回待付款链接与 paymentId")
    void buyMembershipStaysPendingWhenGatewayReturnsQrCode() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member(Member.STATUS_NONE, null)));
        when(paymentRepository.findPendingMemberPayment(MEMBER_ID)).thenReturn(Optional.empty());
        when(paymentRepository.insertPendingMemberPayment(MEMBER_ID, 100, "Alipay")).thenReturn(9);
        when(paymentGateway.pay(any())).thenReturn(Map.of("qrCode", "https://qr.alipay.com/sandbox-test"));

        MemberService.MembershipPurchase purchase = service.buyMembership(MEMBER_ID,
                new MemberDtos.MembershipRequest("Alipay", 100.0, "YEAR"));

        assertFalse(purchase.processed(), "出码不等于已付款");
        assertEquals("https://qr.alipay.com/sandbox-test", purchase.paymentUrl());
        assertEquals(9, purchase.paymentId());
        assertNull(purchase.member().getExpiryDate(), "未付款不得开通会员");
        verify(paymentRepository, never()).markProcessed(anyInt());
        verify(memberRepository, never()).activate(anyInt(), any());
    }

    @Test
    @DisplayName("沙箱：confirm 只有网关确认已付才开通会员；未付时原样返回")
    void confirmMembershipActivatesOnlyAfterGatewayConfirmsPaid() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member(Member.STATUS_NONE, null)));
        var pending = new PaymentRepository.PaymentRecord(11, null, MEMBER_ID, 100, "Alipay", false);
        when(paymentRepository.findPendingMemberPayment(MEMBER_ID)).thenReturn(Optional.of(pending));
        when(paymentGateway.query(11)).thenReturn(Map.of("processed", false));

        MemberService.MembershipPurchase unpaid = service.confirmMembership(MEMBER_ID);
        assertFalse(unpaid.processed());
        verify(paymentRepository, never()).markProcessed(11);
        verify(memberRepository, never()).activate(anyInt(), any());

        when(paymentGateway.query(11)).thenReturn(Map.of("processed", true));
        MemberService.MembershipPurchase paid = service.confirmMembership(MEMBER_ID);

        assertTrue(paid.processed());
        verify(paymentRepository).markProcessed(11);
        verify(memberRepository).activate(MEMBER_ID, TODAY.plusDays(MembershipPlan.YEAR.days()));
        assertEquals(TODAY.plusDays(365), paid.member().getExpiryDate());
    }

    @Test
    @DisplayName("安全：网关说已付但金额不符时，不得判定为已付")
    void confirmRejectsPaidResultWithMismatchedAmount() {
        when(memberRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member(Member.STATUS_NONE, null)));
        var pending = new PaymentRepository.PaymentRecord(11, null, MEMBER_ID, 100, "Alipay", false);
        when(paymentRepository.findPendingMemberPayment(MEMBER_ID)).thenReturn(Optional.of(pending));
        // 网关说已付，但金额是 10 元（应付 100 元）——典型的 out_trade_no 复用
        when(paymentGateway.query(11)).thenReturn(Map.of("processed", true, "amount", "10.00"));

        MemberService.MembershipPurchase result = service.confirmMembership(MEMBER_ID);

        assertFalse(result.processed(), "金额不符不得开通会员");
        verify(paymentRepository, never()).markProcessed(11);
        verify(memberRepository, never()).activate(anyInt(), any());
    }
}
