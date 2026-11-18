package com.resort.shared;

/**
 * 会员。主键即 guest_id，seed 里恒为 1；passwordHash 绝不出现在响应里。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Member {

    private int guestId;
    private String email;
    private String passwordHash;
    private int failedLogins;
    private String membershipStatus;
    private String expiryDate;

    public Member() {
    }

    public Member(int guestId, String email, String passwordHash, int failedLogins, String membershipStatus, String expiryDate) {
        this.guestId = guestId;
        this.email = email;
        this.passwordHash = passwordHash;
        this.failedLogins = failedLogins;
        this.membershipStatus = membershipStatus;
        this.expiryDate = expiryDate;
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

    public String getExpiryDate() {
        return expiryDate;
    }

    public void setExpiryDate(String expiryDate) {
        this.expiryDate = expiryDate;
    }

}
