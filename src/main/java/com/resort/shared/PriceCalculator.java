package com.resort.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 全系统唯一计价入口（api-contract.md §1.5 第 2 条）。任何域不得自己乘 0.9。
 * 金额单位统一「元」、整数；会员折扣在总价上打一次，HALF_UP 取整到整数元。
 */
public class PriceCalculator {

    public static final BigDecimal DISCOUNT_RATE = new BigDecimal("0.9");

    /** 单晚价格：会员资格有效时打 9 折（FR-11 / FR-14）。搜房结果里的 memberPrice 用它算。 */
    public int quote(int nightlyPrice, boolean activeMember) {
        return activeMember ? discount(nightlyPrice) : nightlyPrice;
    }

    /**
     * 订单总价 = 每晚价格逐晚相加 × 房间数，会员再打 9 折（FR-12）。
     * 每晚价格可以不同（FR-16 按天改价），所以传的是每一晚的价格列表。
     */
    public int orderTotal(List<Integer> nightlyPrices, int roomCount, boolean activeMember) {
        if (nightlyPrices == null || nightlyPrices.isEmpty()) {
            throw new IllegalArgumentException("至少要住一晚");
        }
        if (roomCount < 1) {
            throw new IllegalArgumentException("房间数至少为 1");
        }
        int sum = 0;
        for (int price : nightlyPrices) {
            sum = Math.addExact(sum, price);
        }
        int total = Math.multiplyExact(sum, roomCount);
        return activeMember ? discount(total) : total;
    }

    private int discount(int amount) {
        return new BigDecimal(amount)
                .multiply(DISCOUNT_RATE)
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
    }
}
