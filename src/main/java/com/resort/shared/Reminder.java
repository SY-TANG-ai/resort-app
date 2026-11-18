package com.resort.shared;

/**
 * 提醒记录。入住前 1 天一次，去重靠同一 booking 是否已有记录。
 * 与 sql/schema.sql 对应。空壳阶段 Controller 返回 Map，本类不参与序列化；
 * P1 接 Repository / JPA 时按 DS v3.0 补注解，字段名与 api-contract.md §2 保持一致。
 */
public class Reminder {

    private int reminderId;
    private int bookingId;
    private String sendDate;
    private String deliveryStatus;

    public Reminder() {
    }

    public Reminder(int reminderId, int bookingId, String sendDate, String deliveryStatus) {
        this.reminderId = reminderId;
        this.bookingId = bookingId;
        this.sendDate = sendDate;
        this.deliveryStatus = deliveryStatus;
    }

    public int getReminderId() {
        return reminderId;
    }

    public void setReminderId(int reminderId) {
        this.reminderId = reminderId;
    }

    public int getBookingId() {
        return bookingId;
    }

    public void setBookingId(int bookingId) {
        this.bookingId = bookingId;
    }

    public String getSendDate() {
        return sendDate;
    }

    public void setSendDate(String sendDate) {
        this.sendDate = sendDate;
    }

    public String getDeliveryStatus() {
        return deliveryStatus;
    }

    public void setDeliveryStatus(String deliveryStatus) {
        this.deliveryStatus = deliveryStatus;
    }

}
