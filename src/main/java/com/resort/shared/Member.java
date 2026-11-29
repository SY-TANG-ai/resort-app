package com.resort.shared;

import java.time.LocalDate;

/**
 * 会员。主键即 guest_id，与 sql/schema.sql 的 member 表对应。
 * passwordHash 绝不出现在任何响应里（NFR-03）。
 *
 * 域方法 isActiveOn / renewFrom 承载 FR-14 与 FR-15：过期判断和续费算术只写在这里，
 * 其他地方不许自己算到期日（与 PriceCalculator 同一口径原则）。
 */
public class Member {

    /** api-contract.md §1.4 的 MembershipStatus 字面量，数据库同值。 */
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_EXPIRED = "EXPIRED";
    public static final String STATUS_NONE = "NONE";
    /** 第几次失败起提示可以重置密码（RS FR-09：5 trials）。 */
    public static final int RESET_HINT_AFTER = 5;

    private int guestId;
    private String email;
    private String passwordHash;
    private int failedLogins;
    private String membershipStatus;
    private LocalDate expiryDate;

    public Member() {
    }

    public Member(int guestId, String email, String passwordHash, int failedLogins,
                  String membershipStatus, LocalDate expiryDate) {
        this.guestId = guestId;
        this.email = email;
        this.passwordHash = passwordHash;
        this.failedLogins = failedLogins;
        this.membershipStatus = membershipStatus;
        this.expiryDate = expiryDate;
    }

    /**
     * FR-14：会员资格在到期日当天仍然有效，次日起失效。
     * 只认 expiry_date，不认 membership_status——两份数据一旦不一致，以日期为准。
     */
    public boolean isActiveOn(LocalDate date) {
        return expiryDate != null && !date.isAfter(expiryDate);
    }

    /**
     * FR-15：续费从原到期日往后延，剩余天数不丢；已过期或从未开通时从 today 起算。
     * 返回新的到期日，不修改本对象。
     */
    public LocalDate renewFrom(LocalDate today, int days) {
        if (days < 1) {
            throw new IllegalArgumentException("续费天数至少为 1");
        }
        LocalDate base = (expiryDate != null && today.isBefore(expiryDate)) ? expiryDate : today;
        return base.plusDays(days);
    }

    /**
     * FR-09：登录失败一次，累计次数 +1，返回累计后的值（由 Service 决定是否落库）。
     * 计数规则只写在这里，Service 不再自己 failedLogins + 1。
     */
    public int recordLoginFailure() {
        failedLogins = failedLogins + 1;
        return failedLogins;
    }

    /** FR-09：登录成功或重置密码成功后清零失败次数。 */
    public void clearLoginFailures() {
        failedLogins = 0;
    }

    /** FR-09：第 5 次失败及以后提示可以重置密码（不锁账户）。 */
    public boolean isResetOffered() {
        return failedLogins >= RESET_HINT_AFTER;
    }

    public int getGuestId() {
        return guestId;
    }

    public void setGuestId(int guestId) {
        this.guestId = guestId;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public int getFailedLogins() {
        return failedLogins;
    }

    public void setFailedLogins(int failedLogins) {
        this.failedLogins = failedLogins;
    }

    public String getMembershipStatus() {
        return membershipStatus;
    }

    public void setMembershipStatus(String membershipStatus) {
        this.membershipStatus = membershipStatus;
    }

    public LocalDate getExpiryDate() {
        return expiryDate;
    }

    public void setExpiryDate(LocalDate expiryDate) {
        this.expiryDate = expiryDate;
    }
}
