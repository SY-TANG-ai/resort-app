package com.resort.shared;

/**
 * 订房支付和会员费共用的付款校验入口：内部调用 Q6 的 Payment.processPayment()，
 * 再把它抛出的 IllegalArgumentException 换成前端能区分的错误码。
 *
 * 为什么不直接让 ApiExceptionHandler 处理：Q6 的异常只有一种类型，分不出「金额错」还是「方式错」；
 * 这里知道提交的 method，所以能分清。
 */
public final class PaymentCheck {

    private PaymentCheck() {
    }

    /**
     * @return 校验通过、isProcessed() 为 true 的 Payment
     * @throws ApiException BOOKING_NOT_FOUND / INVALID_PAYMENT_METHOD / AMOUNT_MISMATCH
     */
    public static Payment verify(int paymentID, int bookingID, double amount, String method) {
        if (!AmountDue.exists(bookingID)) {
            throw new ApiException(ErrorCode.BOOKING_NOT_FOUND);
        }
        Payment payment = new Payment(paymentID, bookingID, amount, method);
        try {
            payment.processPayment();
        } catch (IllegalArgumentException e) {
            if (!"Alipay".equals(method)) {
                throw new ApiException(ErrorCode.INVALID_PAYMENT_METHOD, "目前只支持支付宝（Alipay），请改用支付宝付款");
            }
            throw new ApiException(ErrorCode.AMOUNT_MISMATCH, "付款金额与应付金额 " + AmountDue.of(bookingID) + " 元不一致，请按页面显示的金额付款");
        }
        return payment;
    }
}
