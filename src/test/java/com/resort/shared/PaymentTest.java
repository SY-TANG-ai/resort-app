package com.resort.shared;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Q6.2 的测试用例，也是 Stage 3 测试登记表里 TC-PAY-xxx 的来源。
 * 订单 1 的应付金额为 1440（与 seed 一致）；测试里用 useLookup 模拟「从 booking 表查总价」。
 */
class PaymentTest {

    @BeforeEach
    void useTestBookings() {
        AmountDue.useLookup(bookingId -> bookingId == 1 ? 1440.0 : null);
    }

    @AfterEach
    void resetLookup() {
        AmountDue.useLookup(bookingId -> null);
    }

    /** TC-PAY-001 正常：金额相等 + Alipay。 */
    @Test
    void alipayWithExactAmountIsProcessed() {
        Payment p = new Payment(1, 1, 1440, "Alipay");
        assertTrue(p.processPayment());
        assertTrue(p.isProcessed());
    }

    /** TC-PAY-002 异常：Wechat 不支持（系统只接 Alipay），金额正确也要拒绝。 */
    @Test
    void wechatIsRejected() {
        Payment p = new Payment(2, 1, 1440, "Wechat");
        assertThrows(IllegalArgumentException.class, p::processPayment);
        assertFalse(p.isProcessed());
    }

    /** TC-PAY-003 异常：金额少付。 */
    @Test
    void underpaymentThrows() {
        Payment p = new Payment(3, 1, 1439, "Alipay");
        assertThrows(IllegalArgumentException.class, p::processPayment);
        assertFalse(p.isProcessed());
    }

    /** TC-PAY-004 异常：金额多付。 */
    @Test
    void overpaymentThrows() {
        Payment p = new Payment(4, 1, 1441, "Alipay");
        assertThrows(IllegalArgumentException.class, p::processPayment);
    }

    /** TC-PAY-005 异常：不支持的支付方式。 */
    @Test
    void unsupportedMethodThrows() {
        Payment p = new Payment(5, 1, 1440, "Cash");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, p::processPayment);
        assertTrue(e.getMessage().contains("Alipay"));
        assertFalse(p.isProcessed());
    }

    /** TC-PAY-006 边界：大小写不同也算非法（"alipay" ≠ "Alipay"）。 */
    @Test
    void methodIsCaseSensitive() {
        Payment p = new Payment(6, 1, 1440, "alipay");
        assertThrows(IllegalArgumentException.class, p::processPayment);
    }

    /** TC-PAY-007 边界：支付方式为空。 */
    @Test
    void nullMethodThrows() {
        Payment p = new Payment(7, 1, 1440, null);
        assertThrows(IllegalArgumentException.class, p::processPayment);
    }

    /** TC-PAY-008 会员费：年卡 bookingID = 0 应付 100；月卡 bookingID = -1 应付 10。 */
    @Test
    void membershipFeeUsesFixedAmount() {
        Payment yearOk = new Payment(8, AmountDue.MEMBERSHIP_BOOKING_ID, 100, "Alipay");
        assertTrue(yearOk.processPayment());
        Payment yearWrong = new Payment(9, AmountDue.MEMBERSHIP_BOOKING_ID, 10, "Alipay");
        assertThrows(IllegalArgumentException.class, yearWrong::processPayment);

        Payment monthOk = new Payment(11, AmountDue.MEMBERSHIP_BOOKING_ID_MONTH, 10, "Alipay");
        assertTrue(monthOk.processPayment());
        Payment monthWrong = new Payment(12, AmountDue.MEMBERSHIP_BOOKING_ID_MONTH, 100, "Alipay");
        assertThrows(IllegalArgumentException.class, monthWrong::processPayment);
    }

    /** TC-PAY-009 异常：订单不存在，没有应付金额可比。 */
    @Test
    void unknownBookingThrows() {
        Payment p = new Payment(10, 999, 1440, "Alipay");
        assertThrows(IllegalArgumentException.class, p::processPayment);
    }

    /** getAmount 原样返回提交金额。 */
    @Test
    void getAmountReturnsSubmittedAmount() {
        assertEquals(1440, new Payment(11, 1, 1440, "Alipay").getAmount());
    }
}
