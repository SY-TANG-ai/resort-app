package com.resort.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 全系统唯一计价入口（api-contract.md §1.5 第 2 条）。
 * 任何域不得自己乘 0.9。金额单位统一「元」，HALF_UP 取整到整数元。
 * 只有 PaymentGateway 向支付宝发请求时才把元换算成分，换算结果不回流到这里。
 */
public class PriceCalculator {

    public static final BigDecimal DISCOUNT_RATE = new BigDecimal("0.9");

    /** 标准总价 = 每晚单价 × 晚数 × 房间数。 */
    public int standardTotal(int nightlyPrice, int nights, int roomCount) {
        return nightlyPrice * nights * roomCount;
    }

    /** 会员总价 = 标准总价 × 0.9，HALF_UP 取整。 */
    public int memberTotal(int standardTotal) {
        return new BigDecimal(standardTotal)
                .multiply(DISCOUNT_RATE)
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
    }

    /** 单晚会员价，供 C-06 报价用。 */
    public int quote(int standardPrice) {
        return memberTotal(standardPrice);
    }
}
