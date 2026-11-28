package com.resort.shared;

/**
 * 提醒投递状态，与 api-contract.md §1.4 一致。发信时才插入 reminder 记录：
 * 已有 SENT 记录的订单不再发；FAILED 的最多再试到共 3 次。
 */
public enum ReminderDeliveryStatus {
    SENT,
    FAILED
}
