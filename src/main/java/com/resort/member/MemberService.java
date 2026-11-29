package com.resort.member;

import com.resort.adapter.MailSender;
import com.resort.shared.AmountDue;
import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;
import com.resort.shared.Guest;
import com.resort.shared.Member;
import com.resort.shared.PaymentCheck;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Locale;

/**
 * 会员域的业务规则（DS §4.2 的 MemberService）。对应 FR-08 / FR-09 / FR-10 / FR-15、NFR-03。
 *
 * 三条硬规则：
 * 1. 密码只存 BCrypt 哈希，响应里绝不出现（NFR-03）；
 * 2. 会员费的金额校验一律走 PaymentCheck → Q6 的 Payment.processPayment()，本类不自己比金额；
 * 3. 登录失败不锁账户，只在第 5 次起把「可重置密码」的提示放进错误消息（契约 §1.5 第 9 条）。
 */
@Service
public class MemberService {

    private static final Logger log = LoggerFactory.getLogger(MemberService.class);

    /** 首次开通会员的有效天数（C-04 样例：一年）。 */
    public static final int MEMBERSHIP_DAYS = 365;
    /** 续费一次增加的天数（C-05 样例：2027-11-18 → 2027-12-18，30 天）。 */
    public static final int RENEW_DAYS = 30;
    /** 契约 §4.1：密码至少 8 位。 */
    public static final int MIN_PASSWORD_LENGTH = 8;
    /** 第几次失败起提示可以重置密码。 */
    public static final int RESET_HINT_AFTER = 5;

    private static final char[] TEMP_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789".toCharArray();

    private final MemberAccountRepository repository;
    private final MailSender mailSender;
    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private final SecureRandom random = new SecureRandom();

    public MemberService(MemberAccountRepository repository, MailSender mailSender) {
        this.repository = repository;
        this.mailSender = mailSender;
    }

    // ---------- C-01 注册 ----------

    /**
     * 注册会员：guest 和 member 两条记录在同一个事务里写。
     * guest.email 与 member.email 写同一个值（schema.sql 注释：前者是联系邮箱，后者是登录账号）。
     */
    @Transactional
    public Member register(String email, String password, Guest guest) {
        String mail = normalizeEmail(email);
        if (mail.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请填写邮箱");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "密码至少 " + MIN_PASSWORD_LENGTH + " 位，请重新设置");
        }
        if (guest == null || isBlank(guest.getName())) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "请填写姓名");
        }
        if (repository.emailExists(mail)) {
            throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        }

        int guestId = repository.nextGuestId();
        guest.setEmail(mail);
        repository.insertGuest(guestId, guest);

        Member member = new Member(guestId, mail, passwordEncoder.encode(password),
                0, Member.STATUS_NONE, null);
        try {
            repository.insertMember(member);
        } catch (DuplicateKeyException e) {
            // 两个请求同时注册同一邮箱时，唯一键会在这里拦下第二个
            throw new ApiException(ErrorCode.DUPLICATE_EMAIL);
        }

        sendQuietly(mail, "会员注册成功",
                "您好 " + guest.getName() + "，您的会员账号已创建，登录邮箱为 " + mail + "。");

        log.info("member registered: guestId={} email={}", guestId, mail);
        return member;
    }

    // ---------- C-02 登录 ----------

    /**
     * 故意不加 @Transactional：失败路径要「先写 failed_logins 再抛异常」，
     * 如果整个方法在事务里，抛出的 ApiException 会把这次计数一起回滚，第 5 次的提示永远不会出现。
     * 这里只有单条 UPDATE，autocommit 就够。
     */
    public LoginResult login(String email, String password) {
        Member member = repository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new ApiException(ErrorCode.INVALID_CREDENTIALS));

        boolean matched = password != null
                && member.getPasswordHash() != null
                && passwordEncoder.matches(password, member.getPasswordHash());

        if (!matched) {
            int failed = member.getFailedLogins() + 1;
            repository.updateFailedLogins(member.getGuestId(), failed);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, failureMessage(failed, member.getEmail()));
        }

        boolean resetOffered = member.getFailedLogins() >= RESET_HINT_AFTER;
        if (member.getFailedLogins() > 0) {
            repository.updateFailedLogins(member.getGuestId(), 0);
        }
        member.setFailedLogins(0);
        return new LoginResult(member, resetOffered);
    }

    /** 第 5 次起把「可以重置」写进消息，满足「消息说明问题、后果和恢复动作」。 */
    private String failureMessage(int failed, String email) {
        String base = "账号或密码错误。";
        if (failed >= RESET_HINT_AFTER) {
            return base + "已连续失败 " + failed + " 次，可向 " + email
                    + " 发送重置邮件获取临时密码，或用正确的密码重新登录。";
        }
        return base + "请重新输入，或先注册一个新账号。";
    }

    // ---------- C-03 重置密码 ----------

    /**
     * 生成 8 位临时密码，BCrypt 后存库、失败次数清零，再用 MailSender 发给会员。
     * 临时密码只出现在邮件正文里，不进日志、不进响应。
     */
    @Transactional
    public boolean requestPasswordReset(String email) {
        Member member = repository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND,
                        "该邮箱尚未注册会员，请先注册"));

        String temporary = temporaryPassword();
        repository.updatePasswordHash(member.getGuestId(), passwordEncoder.encode(temporary));

        boolean sent = mailSender.send(member.getEmail(), "会员密码重置",
                "您的临时密码是 " + temporary + "，请用它登录后尽快修改。");
        log.info("password reset requested: guestId={} sent={}", member.getGuestId(), sent);
        return sent;
    }

    // ---------- C-04 购买会员 / C-05 续费 ----------

    @Transactional
    public Member buyMembership(int memberId, String method, double amount) {
        return applyMembershipPayment(memberId, method, amount, MEMBERSHIP_DAYS, "buy");
    }

    @Transactional
    public Member renew(int memberId, String method, double amount) {
        return applyMembershipPayment(memberId, method, amount, RENEW_DAYS, "renew");
    }

    /**
     * 购买与续费共用：先过 Q6 的金额/方式校验，通过后才写 payment 和会员到期日。
     * 金额单位是「元」的整数，Q6 的接口是 double，转换只在 (int) Math.round 这一处。
     */
    private Member applyMembershipPayment(int memberId, String method, double amount, int days, String action) {
        Member member = repository.findById(memberId)
                .orElseThrow(() -> new ApiException(ErrorCode.MEMBER_NOT_FOUND));

        int paymentId = repository.nextPaymentId();
        // 会员费没有订单，约定 bookingID = 0；金额不符 / 方式不是 Alipay 都会在这里抛出
        PaymentCheck.verify(paymentId, AmountDue.MEMBERSHIP_BOOKING_ID, amount, method);

        int amountYuan = (int) Math.round(amount);
        repository.insertMembershipPayment(paymentId, memberId, amountYuan, method);

        LocalDate today = LocalDate.now();
        LocalDate expiry = member.renewFrom(today, days);
        repository.updateMembership(memberId, Member.STATUS_ACTIVE, expiry);

        member.setMembershipStatus(Member.STATUS_ACTIVE);
        member.setExpiryDate(expiry);
        log.info("membership {}: guestId={} paymentId={} expiry={}", action, memberId, paymentId, expiry);
        return member;
    }

    // ---------- 辅助 ----------

    private void sendQuietly(String to, String subject, String body) {
        try {
            mailSender.send(to, subject, body);
        } catch (RuntimeException e) {
            // 邮件发不出去不应该让注册失败：账号已经建好了
            log.warn("send mail failed: to={} reason={}", to, e.getMessage());
        }
    }

    private String temporaryPassword() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(TEMP_ALPHABET[random.nextInt(TEMP_ALPHABET.length)]);
        }
        return sb.toString();
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
