package com.resort.shared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * TC-BOOK 的领域部分（Customer 域测试阶段 1）：Booking 状态机（FR-18 / DS Fig 3）与延住日期计算（FR-06）。
 * 纯单元测试，不启动 Spring 上下文、不连数据库。
 */
class BookingTest {

    /** DS Fig 3 只允许这三条迁移；其余组合（含自转换、终态出发）一律拒绝。 */
    private static final Set<String> ALLOWED_TRANSITIONS = Set.of(
            "RESERVED->CHECKED_IN",
            "RESERVED->CANCELLED",
            "CHECKED_IN->CHECKED_OUT");

    /** 4 起始 × 4 目标 = 16 种组合，期望值由 Fig 3 推出，避免在测试里逐条抄写。 */
    static Stream<Arguments> allTransitionPairs() {
        return Stream.of(BookingStatus.values())
                .flatMap(from -> Stream.of(BookingStatus.values())
                        .map(to -> Arguments.of(from, to, ALLOWED_TRANSITIONS.contains(from + "->" + to))));
    }

    private static Booking bookingWithStatus(BookingStatus status) {
        return new Booking(1, "R20261118001", 1, "Deluxe",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3), 1, "WEB", "",
                1440, status, LocalDateTime.of(2026, 11, 18, 10, 0));
    }

    @ParameterizedTest(name = "FR-18: {0} -> {1} (allowed={2})")
    @MethodSource("allTransitionPairs")
    @DisplayName("FR-18：只有 DS Fig 3 的三种迁移成功，其余拒绝且不改动状态")
    void onlyFig3TransitionsAreAllowed(BookingStatus from, BookingStatus to, boolean allowed) {
        Booking booking = bookingWithStatus(from);

        assertEquals(allowed, booking.canTransitionTo(to), "canTransitionTo 期望值与 Fig 3 不符");

        if (allowed) {
            booking.transitionTo(to);
            assertEquals(to, booking.getStatus(), "合法迁移必须生效");
        } else {
            assertThrows(IllegalArgumentException.class, () -> booking.transitionTo(to),
                    "非法迁移必须抛业务异常");
            assertEquals(from, booking.getStatus(), "被拒绝的迁移不能改动订单状态");
        }
    }

    @Test
    @DisplayName("FR-18：终态 CHECKED_OUT / CANCELLED 不再接受任何迁移")
    void terminalStatusesAcceptNothing() {
        for (BookingStatus terminal : List.of(BookingStatus.CHECKED_OUT, BookingStatus.CANCELLED)) {
            Booking booking = bookingWithStatus(terminal);
            for (BookingStatus target : BookingStatus.values()) {
                assertFalse(booking.canTransitionTo(target), terminal + " -> " + target + " 必须被拒绝");
            }
        }
    }

    @Test
    @DisplayName("FR-06：延住只生成 [原 checkOut, 新 checkOut) 的日期，不重复生成已占用房晚")
    void extensionNightsCoverOldCheckOutUpToBeforeNewCheckOut() {
        Booking booking = bookingWithStatus(BookingStatus.RESERVED);   // 原 [12-01, 12-03)

        assertEquals(List.of(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4)),
                booking.extensionNights(LocalDate.of(2026, 12, 5)),
                "12-03 延到 12-05 只新增 12-03、12-04 两晚");

        assertEquals(List.of(LocalDate.of(2026, 12, 3)),
                booking.extensionNights(LocalDate.of(2026, 12, 4)),
                "延 1 晚只生成 1 行房晚");
    }

    @Test
    @DisplayName("FR-06：新退房日期不晚于当前退房日期（含相等 / 提前 / 空值）时拒绝延住")
    void extensionRejectsNonLaterCheckOut() {
        Booking booking = bookingWithStatus(BookingStatus.RESERVED);

        assertThrows(IllegalArgumentException.class, () -> booking.extensionNights(null));
        assertThrows(IllegalArgumentException.class, () -> booking.extensionNights(LocalDate.of(2026, 12, 3)),
                "与原退房日期相同不是有效延住");
        assertThrows(IllegalArgumentException.class, () -> booking.extensionNights(LocalDate.of(2026, 12, 2)),
                "比原退房日期更早不是有效延住");
    }
}
