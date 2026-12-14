package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * payment / refund 两张表的读写（契约 §3 归属：Member 域）。
 *
 * 由来：成员 2 在开发阶段 B 为支撑 C-14 付款、C-15 查询、C-16 退款与 15 分钟过期任务先补了
 * booking 一侧的方法；现按《成员1-Member开发与测试指南》§1.1 补上会员费一侧
 * （insertPendingMemberPayment），member 域正式接管整张表。
 *
 * payment 表的语义（契约 §1.5.3 / §6.2）：is_processed 只允许在
 * 「PaymentCheck 通过 + 网关 pay 成功 + 主动查询确认已付」之后由 Service 置位；
 * 本类只提供「插 pending」与「置 processed」两个动作，不做判断。
 *
 * 主键由数据库 AUTO_INCREMENT 生成（schema），插入后经 getGeneratedKeys 取回并返回给调用方。
 */
@Repository
public class PaymentRepository {

    /** payment 行 + refund 的只读快照；Payment 类要保持 Q6 原样，不能加 getter，故另建一个记录。 */
    public record PaymentRecord(int paymentId, Integer bookingId, Integer memberId, int amount,
                                String method, boolean processed) {
    }

    private static final RowMapper<PaymentRecord> MAPPER = (rs, rowNum) -> new PaymentRecord(
            rs.getInt("payment_id"),
            rs.getObject("booking_id", Integer.class),
            rs.getObject("member_id", Integer.class),
            rs.getInt("amount"),
            rs.getString("payment_method"),
            rs.getInt("is_processed") == 1);

    private static final String COLUMNS =
            "payment_id, booking_id, member_id, amount, payment_method, is_processed";

    private final JdbcTemplate jdbc;
    private final BookingNumberProtection numbers;

    public PaymentRepository(JdbcTemplate jdbc, BookingNumberProtection numbers) {
        this.jdbc = jdbc;
        this.numbers = numbers;
    }

    /** 订房支付：member_id 必须为 NULL（schema 的 CHECK 约束）；返回数据库分配的自增 payment_id。 */
    public int insertPendingBookingPayment(int bookingId, int amount, String method) {
        return insertPayment(bookingId, null, amount, method);
    }

    /** 会员费 / 续费：booking_id 必须为 NULL，member_id 有值（CHECK 约束要求二者恰置其一）。 */
    public int insertPendingMemberPayment(int memberId, int amount, String method) {
        return insertPayment(null, memberId, amount, method);
    }

    private int insertPayment(Integer bookingId, Integer memberId, int amount, String method) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO payment (booking_id, member_id, amount, payment_method, is_processed) "
                            + "VALUES (?, ?, ?, ?, 0)", Statement.RETURN_GENERATED_KEYS);
            if (bookingId == null) {
                ps.setNull(1, Types.INTEGER);
            } else {
                ps.setInt(1, bookingId);
            }
            if (memberId == null) {
                ps.setNull(2, Types.INTEGER);
            } else {
                ps.setInt(2, memberId);
            }
            ps.setInt(3, amount);
            ps.setString(4, method);
            return ps;
        }, keyHolder);
        return generatedKey(keyHolder, "payment");
    }

    public Optional<PaymentRecord> findById(int paymentId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE payment_id = ?", MAPPER, paymentId)
                .stream().findFirst();
    }

    public Optional<PaymentRecord> findByBookingIdAndProcessed(int bookingId, boolean processed) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE booking_id = ? AND is_processed = ?",
                        MAPPER, bookingId, processed ? 1 : 0)
                .stream().findFirst();
    }

    /**
     * 会员费 / 续费的未支付行，最近一条。
     *
     * 用途：真实支付宝下 pay() 只返回二维码，付款是异步的 —— 用户重新发起或前端来确认时，
     * 必须复用同一条 pending 记录，否则每点一次「支付」就多一行 payment，
     * 且回调里的 paymentId 会对不上。与订房的 findByBookingIdAndProcessed 对称。
     */
    public Optional<PaymentRecord> findPendingMemberPayment(int memberId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM payment WHERE member_id = ? AND is_processed = 0 "
                        + "ORDER BY payment_id DESC LIMIT 1", MAPPER, memberId)
                .stream().findFirst();
    }

    public boolean hasProcessedPayment(int bookingId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE booking_id = ? AND is_processed = 1", Integer.class, bookingId);
        return count != null && count > 0;
    }

    public void markProcessed(int paymentId) {
        jdbc.update("UPDATE payment SET is_processed = 1, paid_at = CURRENT_TIMESTAMP "
                + "WHERE payment_id = ? AND is_processed = 0", paymentId);
    }

    public record Transaction(int paymentId, String type, String bookingNo, String payer,
                              int amount, String method, boolean processed, LocalDateTime paidAt,
                              String gatewayTradeNo, long refundedAmount, boolean closed) {}

    public List<Transaction> listTransactions() {
        return jdbc.query("""
                SELECT p.payment_id, p.booking_id, b.booking_number_encrypted, b.pii_key_version,
                       CASE WHEN p.booking_id IS NULL THEN m.email ELSE g.name END AS payer,
                       p.amount, p.payment_method, p.is_processed, p.paid_at, p.gateway_trade_no,
                       COALESCE(r.refunded_amount, 0) AS refunded_amount,
                       CASE WHEN p.is_processed = 0 AND (
                           b.status = 'CANCELLED' OR (b.status = 'RESERVED' AND b.created_at <= ?)
                       ) THEN TRUE ELSE FALSE END AS payment_closed
                FROM payment p
                LEFT JOIN booking b ON b.booking_id = p.booking_id
                LEFT JOIN guest g ON g.guest_id = b.guest_id
                LEFT JOIN member m ON m.guest_id = p.member_id
                LEFT JOIN (
                    SELECT payment_id, SUM(amount) AS refunded_amount FROM refund GROUP BY payment_id
                ) r ON r.payment_id = p.payment_id
                ORDER BY p.payment_id DESC
                """, (rs, row) -> new Transaction(rs.getInt("payment_id"),
                rs.getObject("booking_id") == null ? "MEMBERSHIP" : "BOOKING",
                rs.getObject("booking_id") == null ? null : numbers.read(rs, rs.getInt("booking_id")),
                rs.getString("payer"), rs.getInt("amount"), rs.getString("payment_method"),
                rs.getInt("is_processed") == 1, rs.getObject("paid_at", LocalDateTime.class),
                rs.getString("gateway_trade_no"), rs.getLong("refunded_amount"),
                rs.getBoolean("payment_closed")), LocalDateTime.now().minusMinutes(15));
    }

    /** 已退总额，用于 C-16「已付额减累计退款额必须够」。 */
    public int totalRefunded(int paymentId) {
        Integer sum = jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM refund WHERE payment_id = ?",
                Integer.class, paymentId);
        return sum == null ? 0 : sum;
    }

    /** 写一笔退款；返回数据库分配的自增 refund_id。 */
    public int insertRefund(int paymentId, int amount, String reason, LocalDate refundDate) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO refund (payment_id, amount, reason, refund_date) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, paymentId);
            ps.setInt(2, amount);
            ps.setString(3, reason);
            ps.setDate(4, Date.valueOf(refundDate));
            return ps;
        }, keyHolder);
        return generatedKey(keyHolder, "refund");
    }

    private static int generatedKey(KeyHolder keyHolder, String table) {
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("插入 " + table + " 后未取回自增主键");
        }
        return key.intValue();
    }
}
