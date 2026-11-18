package com.resort.shared;

/**
 * 支付记录。booking_id 与 member_id 恰置其一；DB 列 is_processed ↔ Java processed ↔ JSON processed。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Payment {

    private int paymentId;
    private Integer bookingId;
    private Integer memberId;
    private int amount;
    private String paymentMethod;
    private boolean processed;

    public Payment() {
    }

    public Payment(int paymentId, Integer bookingId, Integer memberId, int amount, String paymentMethod, boolean processed) {
        this.paymentId = paymentId;
        this.bookingId = bookingId;
        this.memberId = memberId;
        this.amount = amount;
        this.paymentMethod = paymentMethod;
        this.processed = processed;
    }

    public int getPaymentId() {
        return paymentId;
    }

    public void setPaymentId(int paymentId) {
        this.paymentId = paymentId;
    }

    public Integer getBookingId() {
        return bookingId;
    }

    public void setBookingId(Integer bookingId) {
        this.bookingId = bookingId;
    }

    public Integer getMemberId() {
        return memberId;
    }

    public void setMemberId(Integer memberId) {
        this.memberId = memberId;
    }

    public int getAmount() {
        return amount;
    }

    public void setAmount(int amount) {
        this.amount = amount;
    }

    public String getPaymentMethod() {
        return paymentMethod;
    }

    public void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    public boolean isProcessed() {
        return processed;
    }

    public void setProcessed(boolean processed) {
        this.processed = processed;
    }

    /**
     * Q6 骨架占位：只做白名单与金额校验，不写 processed 字段。
     * 状态写入统一由 BookingService.confirmPayment() 负责（契约 §6.2 唯一写入点）。
     * P1 必须按 assignment sheet 给出的 Payment 类字段与签名逐字替换本方法，只填方法体。
     */
    public void processPayment(int submittedAmount, String method) {
        if (!"ALIPAY".equals(method) && !"WECHAT".equals(method)) {
            throw new IllegalArgumentException("INVALID_PAYMENT_METHOD");
        }
        if (submittedAmount != amount) {
            throw new IllegalArgumentException("AMOUNT_MISMATCH");
        }
    }

}
