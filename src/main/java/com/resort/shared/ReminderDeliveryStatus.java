package com.resort.shared;

/** 提醒投递状态，与 api-contract.md §1.4 一致。去重靠 reminder 记录本身。 */
public enum ReminderDeliveryStatus {
    PENDING,
    SENT,
    FAILED
}
