package com.resort.member;

import com.resort.shared.Guest;
import com.resort.shared.Member;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * member / guest 两张表的数据访问，用 JdbcTemplate（DEV_PLAN §0）。
 * SQL 与 sql/schema.sql 逐列对应，不写 ORM 映射。
 *
 * 为什么叫 MemberAccountRepository：`com.resort.shared` 里已经有一个只读的
 * `MemberRepository`（供 booking 切片查会员是否有效），两个同名类会让 Spring 的默认
 * bean 名都变成 `memberRepository`，容器启动直接抛 ConflictingBeanDefinitionException。
 * 这个类是 member 切片自己的读写仓储，名字区分开。
 *
 * 主键生成：schema.sql 约定「主键显式给值、不用 AUTO_INCREMENT」，所以这里用
 * MAX(id)+1。它要求调用方处在事务里（Service 上有 @Transactional），
 * 单机演示够用；并发多写时会撞主键，需要组内确认是否改成 AUTO_INCREMENT。
 */
@Repository
public class MemberAccountRepository {

    private static final String COLUMNS =
            "guest_id, email, password_hash, failed_logins, membership_status, expiry_date";

    private static final RowMapper<Member> MEMBER_ROW = (rs, rowNum) -> {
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

    public MemberAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Member> findByEmail(String email) {
        List<Member> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM member WHERE email = ?", MEMBER_ROW, email);
        return rows.stream().findFirst();
    }

    public Optional<Member> findById(int guestId) {
        List<Member> rows = jdbc.query(
                "SELECT " + COLUMNS + " FROM member WHERE guest_id = ?", MEMBER_ROW, guestId);
        return rows.stream().findFirst();
    }

    public boolean emailExists(String email) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM member WHERE email = ?", Integer.class, email);
        return n != null && n > 0;
    }

    // ---------- 写入 ----------

    public int nextGuestId() {
        Integer next = jdbc.queryForObject(
                "SELECT COALESCE(MAX(guest_id), 0) + 1 FROM guest", Integer.class);
        return next == null ? 1 : next;
    }

    public int nextPaymentId() {
        Integer next = jdbc.queryForObject(
                "SELECT COALESCE(MAX(payment_id), 0) + 1 FROM payment", Integer.class);
        return next == null ? 1 : next;
    }

    public void insertGuest(int guestId, Guest guest) {
        jdbc.update("INSERT INTO guest (guest_id, name, identity_number, phone, email) VALUES (?, ?, ?, ?, ?)",
                guestId, guest.getName(), guest.getIdentityNumber(), guest.getPhone(), guest.getEmail());
    }

    public void insertMember(Member member) {
        jdbc.update("INSERT INTO member (guest_id, email, password_hash, failed_logins, membership_status, expiry_date) "
                        + "VALUES (?, ?, ?, ?, ?, ?)",
                member.getGuestId(),
                member.getEmail(),
                member.getPasswordHash(),
                member.getFailedLogins(),
                member.getMembershipStatus(),
                member.getExpiryDate() == null ? null : Date.valueOf(member.getExpiryDate()));
    }

    /** 会员费 / 续费的付款记录：booking_id 为 NULL，member_id 有值（CHECK 约束要求二者恰置其一）。 */
    public void insertMembershipPayment(int paymentId, int memberId, int amount, String method) {
        jdbc.update("INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) "
                        + "VALUES (?, NULL, ?, ?, ?, 1)",
                paymentId, memberId, amount, method);
    }

    public void updateFailedLogins(int guestId, int failedLogins) {
        jdbc.update("UPDATE member SET failed_logins = ? WHERE guest_id = ?", failedLogins, guestId);
    }

    public void updatePasswordHash(int guestId, String passwordHash) {
        jdbc.update("UPDATE member SET password_hash = ?, failed_logins = 0 WHERE guest_id = ?",
                passwordHash, guestId);
    }

    public void updateMembership(int guestId, String status, LocalDate expiryDate) {
        jdbc.update("UPDATE member SET membership_status = ?, expiry_date = ? WHERE guest_id = ?",
                status, Date.valueOf(expiryDate), guestId);
    }
}
