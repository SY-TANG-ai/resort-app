package com.resort.member;

import com.resort.adapter.MailSender;
import com.resort.adapter.PaymentGateway;
import com.resort.shared.AmountDue;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.Member;
import com.resort.shared.MemberRepository;
import com.resort.shared.PaymentCheck;
import com.resort.shared.PaymentRepository;
import com.resort.shared.PaymentRepository.PaymentRecord;
import com.resort.shared.GuestRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;

/**
 * 会员域的业务规则（DS §4.2 MemberService；开发指南 §2.3）。对应 FR-08/09/10/14/15、NFR-02/03。
 *
 * 四条硬规则：
 * 1. 密码只存 BCrypt 哈希，响应/日志/异常都不出现（NFR-03）；
 * 2. 会员费金额与支付方式一律走 PaymentCheck → Q6 的 Payment.processPayment()，本类不自己比金额；
 * 3. 登录失败不锁账户，第 5 次起在错误消息里给出「可以重置密码」的恢复动作（FR-09）；
 * 4. 时间一律取注入的 Clock，不在方法里调 LocalDate.now()，否则边界无法测（测试指南 §1.3）。
 */
@Service
public class MemberService {

    private static final Logger log = LoggerFactory.getLogger(MemberService.class);

    /** 临时密码长度（开发指南 §2.3：8 位以上）。 */
    static final int TEMPORARY_PASSWORD_LENGTH = 8;

    private static final char[] TEMP_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789".toCharArray();

    private final MemberRepository memberRepository;
    private final GuestRepository guestRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentGateway paymentGateway;
    private final MailSender mailSender;
    private final Clock clock;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    public MemberService(MemberRepository memberRepository,
                         GuestRepository guestRepository,
                         PaymentRepository paymentRepository,
                         PaymentGateway paymentGateway,
                         MailSender mailSender,
                         Clock clock) {
        this.memberRepository = memberRepository;
        this.guestRepository = guestRepository;
        this.paymentRepository = paymentRepository;
        this.paymentGateway = paymentGateway;
        this.mailSender = mailSender;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ C-01 注册

    /**
     * 注册：Guest 与 Member 两行在同一事务里写（开发指南 §3.1）。
     * guest 由 GuestRepository.insert 分配主键，member 复用同一个 guest_id。
     */
    @Transactional
    public Member register(MemberDtos.RegisterRequest request) {
        String email = normalizeEmail(request.email());
        if (memberRepository.existsByEmail(email)) {
            throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        }

        Guest guest = new Guest(0, request.name().trim(), request.identityNumber(), request.phone(), email);
        guestRepository.insert(guest);

        Member member = new Member(guest.getGuestId(), email, passwordEncoder.encode(request.password()),
                0, Member.STATUS_NONE, null);
        try {
            memberRepository.insert(member);
        } catch (DuplicateKeyException e) {
            // 两个请求同时注册同一邮箱时，member.email 的唯一键在这里拦下第二个
            throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        }

        sendQuietly(email, "会员注册成功",
                "您好 " + guest.getName() + "，您的会员账号已创建，登录邮箱为 " + email + "。");
        log.info("member registered: guestId={} email={}", guest.getGuestId(), email);
        return member;
    }

    // ------------------------------------------------------------------ C-02 登录

    /**
     * 登录。**故意不加 @Transactional**：失败路径要「先写 failed_logins 再抛异常」，
     * 若整个方法在事务里，抛出的 ApiException 会把这次计数一起回滚，
     * 第 5 次的提示就永远不会出现（DEF-01，实机连错 5 次才暴露的问题）。
     */
    public LoginResult login(MemberDtos.LoginRequest request) {
        Member member = memberRepository.findByEmail(normalizeEmail(request.email()))
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_CREDENTIALS));

        boolean matched = member.getPasswordHash() != null
                && passwordEncoder.matches(request.password(), member.getPasswordHash());

        if (!matched) {
            int failed = member.recordLoginFailure();
            memberRepository.updateLoginState(member.getGuestId(), failed);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, failureMessage(failed, member.getEmail()));
        }

        boolean resetOffered = member.isResetOffered();
        if (member.getFailedLogins() > 0) {
            memberRepository.updateLoginState(member.getGuestId(), 0);
        }
        member.clearLoginFailures();
        return new LoginResult(member.getGuestId(), member.isActiveOn(today()), resetOffered, member.getExpiryDate());
    }

    /** 第 5 次起把「可以重置」写进消息，满足「消息说明问题、后果和恢复动作」。 */
    private static String failureMessage(int failed, String email) {
        String base = "账号或密码错误。";
        if (failed >= Member.RESET_HINT_AFTER) {
            return base + "已连续失败 " + failed + " 次，可向 " + email
                    + " 发送重置邮件获取临时密码，或用正确的密码重新登录。";
        }
        return base + "请重新输入，或先注册一个新账号。";
    }

    // ------------------------------------------------------------------ C-03 重置密码

    /**
     * 生成临时密码，只保存 BCrypt 哈希，清零失败计数，再用 MailSender 发给会员。
     * 临时密码只出现在邮件正文里，不进日志、不进响应。
     */
    @Transactional
    public boolean requestPasswordReset(MemberDtos.PasswordResetRequest request) {
        Member member = memberRepository.findByEmail(normalizeEmail(request.email()))
                .orElseThrow(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND,
                        "该邮箱尚未注册会员，请先注册"));

        String temporary = generateTemporaryPassword();
        memberRepository.updatePassword(member.getGuestId(), passwordEncoder.encode(temporary));

        boolean sent = mailSender.send(member.getEmail(), "会员密码重置",
                "您的临时密码是 " + temporary + "，请用它登录后尽快修改。");
        log.info("password reset requested: guestId={} sent={}", member.getGuestId(), sent);
        return sent;
    }

    /** 8 位随机临时密码；去掉了容易混淆的 0/O/1/l/I。 */
    String generateTemporaryPassword() {
        StringBuilder sb = new StringBuilder(TEMPORARY_PASSWORD_LENGTH);
        for (int i = 0; i < TEMPORARY_PASSWORD_LENGTH; i++) {
            sb.append(TEMP_ALPHABET[random.nextInt(TEMP_ALPHABET.length)]);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ C-04 购买 / C-05 续费

    /**
     * C-04：按档位**开通**会员，仅对「非有效会员」生效。
     * 已是有效会员（`isActiveOn(今天)`）应走 C-05 续费，这里返回 {@code ALREADY_MEMBER}，
     * 不产生任何支付记录（契约 §4.1 C-04 行）。
     * 起算日取 max(今天, 原到期日)：对未开通/已过期的会员就是从支付确认日起算。
     *
     * 真实支付宝下 pay() 只返回二维码，付款是异步的：此时**不开通会员**，
     * 返回 {@code processed=false} + 待付款链接，由 C-04 的 confirm 入口在付款后完成开通。
     */
    @Transactional
    public MembershipPurchase buyMembership(int memberId, MemberDtos.MembershipRequest request) {
        MembershipPlan plan = MembershipPlan.from(request.plan());
        Member member = loadMember(memberId);
        if (member.isActiveOn(today())) {
            throw new ApiException(ErrorCode.ALREADY_MEMBER);
        }
        PaymentStart payment = chargeMembershipFee(member, plan, request);
        if (!payment.processed()) {
            log.info("membership purchase pending payment: guestId={} paymentId={}", memberId, payment.paymentId());
            return new MembershipPurchase(member, payment.paymentId(), payment.amount(), false, payment.paymentUrl());
        }
        LocalDate expiry = member.renewFrom(today(), plan.days());
        memberRepository.activate(memberId, expiry);
        member.setMembershipStatus(Member.STATUS_ACTIVE);
        member.setExpiryDate(expiry);
        log.info("membership activated: guestId={} plan={} expiry={}", memberId, plan, expiry);
        return new MembershipPurchase(member, payment.paymentId(), payment.amount(), true, null);
    }

    /**
     * C-05：按档位**续费**，仅对「已是会员」生效（买过至少一次，即 `expiry_date` 非空）。
     * 从未开通的会员（`expiry_date = null`）应走 C-04 购买，这里返回 {@code NOT_MEMBER}。
     * 续费从 max(到期日, 今天) 往后延，剩余天数不丢（FR-14 / FR-15）。
     */
    @Transactional
    public MembershipPurchase renew(int memberId, MemberDtos.MembershipRequest request) {
        MembershipPlan plan = MembershipPlan.from(request.plan());
        Member member = loadMember(memberId);
        if (member.getExpiryDate() == null) {
            throw new ApiException(ErrorCode.NOT_MEMBER);
        }
        PaymentStart payment = chargeMembershipFee(member, plan, request);
        if (!payment.processed()) {
            log.info("membership renewal pending payment: guestId={} paymentId={}", memberId, payment.paymentId());
            return new MembershipPurchase(member, payment.paymentId(), payment.amount(), false, payment.paymentUrl());
        }
        LocalDate expiry = member.renewFrom(today(), plan.days());
        memberRepository.renew(memberId, expiry);
        member.setMembershipStatus(Member.STATUS_ACTIVE);
        member.setExpiryDate(expiry);
        log.info("membership renewed: guestId={} plan={} expiry={}", memberId, plan, expiry);
        return new MembershipPurchase(member, payment.paymentId(), payment.amount(), true, null);
    }

    /**
     * 异步支付的确认入口（真实支付宝）。
     *
     * 复用最近一条未支付的会员费记录，主动查询网关：只有网关确认已付才 markProcessed 并延长会员。
     * 未付款时返回 {@code processed=false}，不改任何会员状态，也不抛错 ——
     * 前端可以轮询这个入口，直到 processed 变 true。
     */
    @Transactional
    public MembershipPurchase confirmMembership(int memberId) {
        Member member = loadMember(memberId);
        PaymentRecord pending = paymentRepository.findPendingMemberPayment(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.PAYMENT_NOT_FOUND,
                        "没有待支付的会员费记录"));
        boolean paid;
        try {
            paid = gatewayConfirmedPaid(paymentGateway.query(pending.paymentId()), pending.amount());
        } catch (RuntimeException e) {
            paid = false;   // 网关查不到 / 超时：按未付款处理，让前端继续轮询
        }
        if (!paid) {
            return new MembershipPurchase(member, pending.paymentId(), pending.amount(), false, null);
        }
        paymentRepository.markProcessed(pending.paymentId());
        MembershipPlan plan = planFor(pending.amount());
        LocalDate expiry = member.renewFrom(today(), plan.days());
        if (member.getExpiryDate() == null) {
            memberRepository.activate(memberId, expiry);
        } else {
            memberRepository.renew(memberId, expiry);
        }
        member.setMembershipStatus(Member.STATUS_ACTIVE);
        member.setExpiryDate(expiry);
        log.info("membership confirmed from pending payment: guestId={} paymentId={} expiry={}",
                memberId, pending.paymentId(), expiry);
        return new MembershipPurchase(member, pending.paymentId(), pending.amount(), true, null);
    }

    /** 未支付行的金额反推档位：10 → 月卡，100 → 年卡（与 AmountDue 的会员费常量同源）。 */
    private static MembershipPlan planFor(int amount) {
        if (amount == (int) AmountDue.MEMBERSHIP_FEE_MONTH) {
            return MembershipPlan.MONTH;
        }
        if (amount == (int) AmountDue.MEMBERSHIP_FEE) {
            return MembershipPlan.YEAR;
        }
        throw new ApiException(ErrorCode.AMOUNT_MISMATCH,
                "未支付的会员费金额不是合法档位：" + amount + " 元");
    }

    /** 加载会员行；不存在统一按 MEMBER_NOT_FOUND（C-04 / C-05 的共同前置）。 */
    private Member loadMember(int memberId) {
        return memberRepository.findById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND));
    }

    /**
     * 购买与续费共用的支付链（开发指南 §3.4）：
     * PaymentCheck → 复用/插入 pending 行 → gateway pay → 主动 query → 确认已付才 markProcessed。
     *
     * 顺序说明：先做 PaymentCheck 再插 pending 行，与 BookingService.confirmPayment 保持一致，
     * 这样金额/方式错误时数据库里不会留下孤儿 pending 记录。
     *
     * 返回值区分三种情况：
     *  - 网关直接确认已付（Stub / dev）：processed=true；
     *  - 网关返回二维码（真实支付宝 precreate）：processed=false + paymentUrl，会员此时不开通；
     *  - 网关既不确认也没有二维码：processed=false 且 paymentUrl 为空，同样不开通。
     * 早期实现在第三种情况下抛 INTERNAL_ERROR，等价于「付不了也开不了」，
     * 在沙箱下会让会员购买 100% 失败。
     */
    private PaymentStart chargeMembershipFee(Member member, MembershipPlan plan, MemberDtos.MembershipRequest request) {
        int memberId = member.getGuestId();
        int amount = (int) Math.round(request.amount());

        // 会员费按档位有两条虚拟 bookingID（年卡 0 / 月卡 -1，见 AmountDue）；
        // 金额不符 / 方式不是 Alipay 都在这里抛出
        PaymentCheck.verify(0, feeBookingId(plan), request.amount(), request.method());

        // 复用未支付行：用户重复点「支付」不应该每次都新建一条 payment
        int paymentId = paymentRepository.findPendingMemberPayment(memberId)
                .map(PaymentRecord::paymentId)
                .orElseGet(() -> paymentRepository.insertPendingMemberPayment(memberId, amount, request.method()));

        Object initiation = paymentGateway.pay(Map.of(
                "paymentId", paymentId,
                "memberId", memberId,
                "amount", request.amount(),
                "method", request.method()));
        String payUrl = payUrlOf(initiation);
        if (payUrl != null) {
            return new PaymentStart(paymentId, amount, false, payUrl);
        }
        if (gatewayConfirmedPaid(paymentGateway.query(paymentId), amount)) {
            paymentRepository.markProcessed(paymentId);
            log.info("membership payment processed: guestId={} paymentId={} amount={}", memberId, paymentId, amount);
            return new PaymentStart(paymentId, amount, true, null);
        }
        return new PaymentStart(paymentId, amount, false, null);
    }

    /** 购买/续费的结果：processed=false 表示支付尚未完成，会员未开通，paymentUrl 为待付款链接（可能为空）。 */
    public record MembershipPurchase(Member member, int paymentId, int amount, boolean processed, String paymentUrl) {
    }

    /** 支付链的内部结果，只在本类内部流转。 */
    private record PaymentStart(int paymentId, int amount, boolean processed, String paymentUrl) {
    }

    /** 网关主动查询的返回里 processed=true 表示已付；Stub 与支付宝 adapter 返回同形状的 Map。 */
    /**
     * 网关确认已付，**并且金额与本站应付一致**。
     *
     * 为什么必须校验金额：out_trade_no 由 paymentId 派生，而 paymentId 可能被复用
     * （业务事务回滚会释放自增号）。2026-12-14 实测：一笔 100 元会员费的交易占用了
     * c2-21，订房 1960 元又拿到同一个号，只判 processed 就会把订房误标成已付。
     * 网关返回里带 total_amount 时一并比对，金额对不上按未付处理。
     */
    private static boolean gatewayConfirmedPaid(Object queryResult, int expectedAmount) {
        if (!(queryResult instanceof Map<?, ?> result) || !Boolean.TRUE.equals(result.get("processed"))) {
            return false;
        }
        Object gatewayAmount = result.get("amount");
        if (gatewayAmount == null) {
            return true;   // Stub 等实现不带金额，保持原有行为
        }
        try {
            return Math.abs(Double.parseDouble(String.valueOf(gatewayAmount)) - expectedAmount) < 0.01;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * 网关返回的付款入口：page.pay 给 {@code paymentUrl}，precreate 给 {@code qrCode}。
     * 两种都当「待付款链接」返回给前端，由前端决定是打开收银台还是展示二维码。
     */
    private static String payUrlOf(Object initiation) {
        if (initiation instanceof Map<?, ?> receipt) {
            for (String key : new String[]{"paymentUrl", "qrCode"}) {
                if (receipt.get(key) instanceof String url && !url.isBlank()) {
                    return url;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ 辅助

    /** 档位 → AmountDue 的会员费虚拟订单号（年卡 0、月卡 -1）。 */
    static int feeBookingId(MembershipPlan plan) {
        return plan == MembershipPlan.MONTH
                ? AmountDue.MEMBERSHIP_BOOKING_ID_MONTH
                : AmountDue.MEMBERSHIP_BOOKING_ID;
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private void sendQuietly(String to, String subject, String body) {
        try {
            mailSender.send(to, subject, body);
        } catch (RuntimeException e) {
            // 邮件发不出去不应让注册失败：账号已经建好了
            log.warn("send mail failed: to={} reason={}", to, e.getMessage());
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
