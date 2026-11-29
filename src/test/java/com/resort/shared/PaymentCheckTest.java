package com.resort.shared;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PaymentCheck 把 Q6 的 IllegalArgumentException 换成可区分的错误码（契约 §1.6）。 */
class PaymentCheckTest {

    @BeforeEach
    void useTestBookings() {
        AmountDue.useLookup(bookingId -> bookingId == 1 ? 1440.0 : null);
    }

    @AfterEach
    void resetLookup() {
        AmountDue.useLookup(bookingId -> null);
    }

    @Test
    void validPaymentPasses() {
        assertTrue(PaymentCheck.verify(1, 1, 1440, "Alipay").isProcessed());
    }

    @Test
    void wrongMethodGivesInvalidPaymentMethod() {
        ApiException e = assertThrows(ApiException.class, () -> PaymentCheck.verify(1, 1, 1440, "Wechat"));
        assertEquals(ErrorCode.INVALID_PAYMENT_METHOD, e.getCode());
    }

    @Test
    void wrongAmountGivesAmountMismatch() {
        ApiException e = assertThrows(ApiException.class, () -> PaymentCheck.verify(1, 1, 1000, "Alipay"));
        assertEquals(ErrorCode.AMOUNT_MISMATCH, e.getCode());
    }

    /** 方式和金额都错时，先报方式错（Q6 先检查方式）。 */
    @Test
    void wrongMethodIsReportedBeforeWrongAmount() {
        ApiException e = assertThrows(ApiException.class, () -> PaymentCheck.verify(1, 1, 1000, "Cash"));
        assertEquals(ErrorCode.INVALID_PAYMENT_METHOD, e.getCode());
    }

    @Test
    void unknownBookingGivesBookingNotFound() {
        ApiException e = assertThrows(ApiException.class, () -> PaymentCheck.verify(1, 999, 1440, "Alipay"));
        assertEquals(ErrorCode.BOOKING_NOT_FOUND, e.getCode());
    }

    @Test
    void membershipFeeUsesBookingIdZero() {
        assertTrue(PaymentCheck.verify(1, AmountDue.MEMBERSHIP_BOOKING_ID, 100, "Alipay").isProcessed());
        assertTrue(PaymentCheck.verify(2, AmountDue.MEMBERSHIP_BOOKING_ID_MONTH, 10, "Alipay").isProcessed());
    }
}
