package com.resort.shared;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 一次入住提醒的发送尝试（reminder 表）。Owner：成员 3。
 * 每次尝试一行：成功记 SENT，失败记 FAILED。所以「已经试了几次」= 该订单的行数，
 * 有 SENT 行就不再发，总尝试数最多 3 次（见 ReminderService）。
 */
public class Reminder {

    private final int reminderId;
    private final int bookingId;
    private final LocalDate sendDate;
    private final ReminderDeliveryStatus deliveryStatus;
    private final LocalDateTime attemptedAt;

    public Reminder(int reminderId, int bookingId, LocalDate sendDate,
                    ReminderDeliveryStatus deliveryStatus, LocalDateTime attemptedAt) {
        this.reminderId = reminderId;
        this.bookingId = bookingId;
        this.sendDate = sendDate;
        this.deliveryStatus = deliveryStatus;
        this.attemptedAt = attemptedAt;
    }

    public int getReminderId() {
        return reminderId;
    }

    public int getBookingId() {
        return bookingId;
    }

    public LocalDate getSendDate() {
        return sendDate;
    }

    public ReminderDeliveryStatus getDeliveryStatus() {
        return deliveryStatus;
    }

    public LocalDateTime getAttemptedAt() {
        return attemptedAt;
    }
}
