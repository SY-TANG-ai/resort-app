package com.resort.shared;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Optional;

/**
 * payment / refund 两张表的读写（契约 §3 归属：Member 域）。
 *
 * 由来：成员 2 在开发阶段 B 为支撑 C-14 付款、C-15 查询、C-16 退款与 15 分钟过期任务先补了
 * booking 一侧的方法；现按《成员1-Member开发与测试指南》§1.1 补上会员费一侧
 * （insertPendingMemberPayment），member 域正式接管整张表。
 *
 * payment 表的语义（契约 §1.5.3 / §6.2）：is_processed 只允许在
 * 「PaymentCheck 通过 + 网关 pay 成功 + 主动 query 完成」之后由 Service 置位；
 * 本类只提供「插 pending」与「置 processed」两个动作，不做判断。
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

    public PaymentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int nextPaymentId() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(payment_id), 0) FROM payment", Integer.class);
        return (max == null ? 0 : max) + 1;
    }

    public int nextRefundId() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(refund_id), 0) FROM refund", Integer.class);
        return (max == null ? 0 : max) + 1;
    }

    /** 订房支付：member_id 必须为 NULL（schema 的 CHECK 约束）。 */
    public void insertPendingBookingPayment(int paymentId, int bookingId, int amount, String method) {
        jdbc.update("INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) "
                + "VALUES (?, ?, NULL, ?, ?, 0)", paymentId, bookingId, amount, method);
    }

    /** 会员费 / 续费：booking_id 必须为 NULL，member_id 有值（schema 的 CHECK 约束要求二者恰置其一）。 */
    public void insertPendingMemberPayment(int paymentId, int memberId, int amount, String method) {
        jdbc.update("INSERT INTO payment (payment_id, booking_id, member_id, amount, payment_method, is_processed) "
                + "VALUES (?, NULL, ?, ?, ?, 0)", paymentId, memberId, amount, method);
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

    public boolean hasProcessedPayment(int bookingId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment WHERE booking_id = ? AND is_processed = 1", Integer.class, bookingId);
        return count != null && count > 0;
    }

    public void markProcessed(int paymentId) {
        jdbc.update("UPDATE payment SET is_processed = 1 WHERE payment_id = ?", paymentId);
    }

    /** 已退总额，用于 C-16「已付额减累计退款额必须够」。 */
    public int totalRefunded(int paymentId) {
        Integer sum = jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM refund WHERE payment_id = ?",
                Integer.class, paymentId);
        return sum == null ? 0 : sum;
    }

    public void insertRefund(int refundId, int paymentId, int amount, String reason, LocalDate refundDate) {
        jdbc.update("INSERT INTO refund (refund_id, payment_id, amount, reason, refund_date) VALUES (?, ?, ?, ?, ?)",
                refundId, paymentId, amount, reason, Date.valueOf(refundDate));
    }
}
