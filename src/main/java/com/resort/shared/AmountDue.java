package com.resort.shared;

import java.util.function.IntFunction;

/**
 * 「应付金额」查询，给 Q6 的 Payment.processPayment() 用。
 * Q6 的方法没有参数，只能按 bookingID 查应付多少，所以这里提供一个按 bookingID 查总价的入口。
 *
 * 金额只存一份：数据来自 booking.total，本类不自己保存。
 * BookingService 启动时用 useLookup(...) 告诉本类怎么查（空壳阶段查 seed 值，P1 改成查数据库）。
 * 约定 bookingID = 0 表示会员费 / 续费，金额固定为 MEMBERSHIP_FEE。
 */
public final class AmountDue {

    public static final int MEMBERSHIP_BOOKING_ID = 0;
    public static final double MEMBERSHIP_FEE = 99;

    /** 按 bookingID 返回订单总价；订单不存在返回 null。 */
    private static volatile IntFunction<Double> totalLookup = bookingID -> null;

    private AmountDue() {
    }

    public static void useLookup(IntFunction<Double> lookup) {
        totalLookup = lookup;
    }

    public static boolean exists(int bookingID) {
        return bookingID == MEMBERSHIP_BOOKING_ID || totalLookup.apply(bookingID) != null;
    }

    /** 查不到订单时抛 IllegalArgumentException，与 Q6 的异常类型一致。 */
    public static double of(int bookingID) {
        if (bookingID == MEMBERSHIP_BOOKING_ID) {
            return MEMBERSHIP_FEE;
        }
        Double total = totalLookup.apply(bookingID);
        if (total == null) {
            throw new IllegalArgumentException("No amount due for booking " + bookingID);
        }
        return total;
    }
}
