package com.resort.shared;

/**
 * DS Fig 3 的四个订单状态，与 api-contract.md §1.4 一致。
 * 大小写敏感、全大写。不加 CONFIRMED：是否已付用 payment.processed 区分。
 * 若小组改主意要加 CONFIRMED，必须同步改 DS Fig 3、契约版本号 +1 并全组广播。
 */
public enum BookingStatus {
    RESERVED,
    CHECKED_IN,
    CHECKED_OUT,
    CANCELLED
}
