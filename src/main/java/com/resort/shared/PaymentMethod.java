package com.resort.shared;

/**
 * Q6 Payment.processPayment() 的合法支付方式白名单。
 * 只有 ALIPAY / WECHAT 合法，其余抛 IllegalArgumentException。
 */
public enum PaymentMethod {
    ALIPAY,
    WECHAT
}
