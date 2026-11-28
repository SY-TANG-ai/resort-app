package com.resort.shared;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** TC-PRICE：计价口径（契约 §1.5 第 2 条），FR-11 / FR-12 / FR-14。 */
class PriceCalculatorTest {

    private final PriceCalculator calc = new PriceCalculator();

    @Test
    void nonMemberPaysFullPrice() {
        assertEquals(800, calc.quote(800, false));
    }

    @Test
    void activeMemberGetsNinetyPercent() {
        assertEquals(720, calc.quote(800, true));
    }

    /** seed 的 R20261118001：2 晚 × 800 × 1 间，会员 → 1440。 */
    @Test
    void seedBookingTotalIs1440() {
        assertEquals(1440, calc.orderTotal(List.of(800, 800), 1, true));
    }

    /** 每晚价格不同时逐晚相加：(800 + 1000) × 2 间 = 3600，会员 3240。 */
    @Test
    void differentNightlyPricesAreAddedUp() {
        assertEquals(3600, calc.orderTotal(List.of(800, 1000), 2, false));
        assertEquals(3240, calc.orderTotal(List.of(800, 1000), 2, true));
    }

    /** HALF_UP：805 × 0.9 = 724.5 → 725；803 × 0.9 = 722.7 → 723。 */
    @Test
    void discountRoundsHalfUp() {
        assertEquals(725, calc.quote(805, true));
        assertEquals(723, calc.quote(803, true));
    }

    /** 折扣在总价上只打一次，不是每晚先打折再相加：(805 + 805) × 0.9 = 1449，而不是 725 + 725 = 1450。 */
    @Test
    void discountIsAppliedOnceOnTheTotal() {
        assertEquals(1449, calc.orderTotal(List.of(805, 805), 1, true));
    }

    @Test
    void zeroNightsOrZeroRoomsIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> calc.orderTotal(List.of(), 1, false));
        assertThrows(IllegalArgumentException.class, () -> calc.orderTotal(List.of(800), 0, false));
    }
}
