package com.resort.shared;

/**
 * 每房每天的房态，由管理员设置（FR-16）。与 api-contract.md §1.4 一致。
 * 「被订走」不记在这里，只看 booking_night 有没有行，避免同一件事存两份。
 */
public enum RoomAvailabilityStatus {
    AVAILABLE,
    BLOCKED
}
