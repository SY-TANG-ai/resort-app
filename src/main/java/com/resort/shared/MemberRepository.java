package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Optional;

/**
 * member 表的读写（契约 §3 归属：Member 域）。
 *
 * 由来：成员 2 在开发阶段 B 为打通下单链路先补了一个只读版本（findById），
 * 现按《成员1-Member开发与测试指南》§1.1 的方法表补全，member 域正式接管。
 *
 * 语义约定：
 *  - 不提供任何返回 password hash 的对外 DTO；hash 只在 Service 内部比对（NFR-03）。
 *  - 主键即 guest_id（member.guest_id 是 guest.guest_id 的外键），由 GuestRepository.insert 分配。
 *  - activate / renew 都只改 membership_status 与 expiry_date，续费日期算术由
 *    Member.renewFrom 决定，仓储不参与计算。
 */
@Repository
public class MemberRepository {

    private static final String COLUMNS =
            "guest_id, email, password_hash, failed_logins, membership_status, expiry_date";

    private static final RowMapper<Member> MAPPER = (rs, rowNum) -> {
        Date expiry = rs.getDate("expiry_date");
        return new Member(
                rs.getInt("guest_id"),
                rs.getString("email"),
                rs.getString("password_hash"),
                rs.getInt("failed_logins"),
                rs.getString("membership_status"),
                expiry == null ? null : expiry.toLocalDate());
    };

    private final JdbcTemplate jdbc;

    public MemberRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsByEmail(String email) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email);
        return count != null && count > 0;
    }

    public Optional<Member> findByEmail(String email) {
        return jdbc.query("SELECT " + COLUMNS + " FROM member WHERE email = ?", MAPPER, email)
                .stream().findFirst();
    }

    /** 会员折扣判断用（Room Service 也调这条，见开发指南 §3.2）。 */
    public Optional<Member> findById(int guestId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM member WHERE guest_id = ?", MAPPER, guestId)
                .stream().findFirst();
    }

    /** guest_id 由 GuestRepository.insert 先分配好，这里只写 member 行。 */
    public void insert(Member member) {
        jdbc.update("INSERT INTO member (guest_id, email, password_hash, failed_logins, membership_status, expiry_date) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                member.getGuestId(),
                member.getEmail(),
                member.getPasswordHash(),
                member.getFailedLogins(),
                member.getMembershipStatus(),
                member.getExpiryDate() == null ? null : Date.valueOf(member.getExpiryDate()));
    }

    /** FR-09：登录失败计数 +1 或清零。 */
    public void updateLoginState(int guestId, int failedLogins) {
        jdbc.update("UPDATE member SET failed_logins = ? WHERE guest_id = ?", failedLogins, guestId);
    }

    /** C-03：重置密码同时清零失败计数（改了密码就重新计数）。 */
    public void updatePassword(int guestId, String passwordHash) {
        jdbc.update("UPDATE member SET password_hash = ?, failed_logins = 0 WHERE guest_id = ?",
                passwordHash, guestId);
    }

    /** C-04：首次开通会员，从确认日为起点。 */
    public void activate(int guestId, LocalDate expiryDate) {
        jdbc.update("UPDATE member SET membership_status = ?, expiry_date = ? WHERE guest_id = ?",
                Member.STATUS_ACTIVE, Date.valueOf(expiryDate), guestId);
    }

    /** C-05：续费只改到期日；status 一并置 ACTIVE（过期后续费同样适用）。 */
    public void renew(int guestId, LocalDate newExpiryDate) {
        jdbc.update("UPDATE member SET membership_status = ?, expiry_date = ? WHERE guest_id = ?",
                Member.STATUS_ACTIVE, Date.valueOf(newExpiryDate), guestId);
    }
}
