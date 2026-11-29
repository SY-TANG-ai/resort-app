package com.resort.shared;

import java.util.function.IntFunction;

/**
 * 「应付金额」查询，给 Q6 的 Payment.processPayment() 用。
 * Q6 的方法没有参数，只能按 bookingID 查应付多少，所以这里提供一个按 bookingID 查总价的入口。
 *
 * 金额只存一份：订房金额来自 booking.total，本类不自己保存；
 * BookingService 启动时用 useLookup(...) 告诉本类怎么查。
 *
 * 会员费按档位分两条虚拟 bookingID（契约 §1.5 第 3 条）：
 *   0   = 年卡（YEAR，365 天），100 元  —— 沿用原「bookingID = 0 表示会员费」的约定，保持向后兼容
 *   -1  = 月卡（MONTH，30 天），10 元   —— 负数不会与真实订单号（正数）冲突
 * 会员费的价格是 2026-11-29 组内暂定的值（RS/DS 均未规定），改价只改这两个常量。
 */
public final class AmountDue {

    /** 年卡会员费的虚拟 bookingID（沿用旧约定）。 */
    public static final int MEMBERSHIP_BOOKING_ID = 0;
    /** 月卡会员费的虚拟 bookingID。 */
    public static final int MEMBERSHIP_BOOKING_ID_MONTH = -1;

    /** 年卡会员费（元）。 */
    public static final double MEMBERSHIP_FEE = 100;
    /** 月卡会员费（元）。 */
    public static final double MEMBERSHIP_FEE_MONTH = 10;

    /** 按 bookingID 返回订单总价；订单不存在返回 null。 */
    private static volatile IntFunction<Double> totalLookup = bookingID -> null;

    private AmountDue() {
    }

    public static void useLookup(IntFunction<Double> lookup) {
        totalLookup = lookup;
    }

    /** 是否为会员费的虚拟订单号（年卡或月卡）。 */
    public static boolean isMembership(int bookingID) {
        return bookingID == MEMBERSHIP_BOOKING_ID || bookingID == MEMBERSHIP_BOOKING_ID_MONTH;
    }

    public static boolean exists(int bookingID) {
        return isMembership(bookingID) || totalLookup.apply(bookingID) != null;
    }

    /** 查不到订单时抛 IllegalArgumentException，与 Q6 的异常类型一致。 */
    public static double of(int bookingID) {
        if (bookingID == MEMBERSHIP_BOOKING_ID) {
            return MEMBERSHIP_FEE;
        }
        if (bookingID == MEMBERSHIP_BOOKING_ID_MONTH) {
            return MEMBERSHIP_FEE_MONTH;
        }
        Double total = totalLookup.apply(bookingID);
        if (total == null) {
            throw new IllegalArgumentException("No amount due for booking " + bookingID);
        }
        return total;
    }
}
