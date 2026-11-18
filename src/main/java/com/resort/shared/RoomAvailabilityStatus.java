package com.resort.shared;

/** 每房每天的房态，与 api-contract.md §1.4 一致。 */
public enum RoomAvailabilityStatus {
    AVAILABLE,
    OCCUPIED,
    BLOCKED
}
