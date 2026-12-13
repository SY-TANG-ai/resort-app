package com.resort.adapter;

import java.time.LocalDate;

/**
 * 系统发出的邮件模板（Owner：成员 3），英文，与注册 / 找回密码邮件和网页保持一致。
 * 每类邮件的标题前缀不同，收件人和日志里一眼能分清。
 * 注册验证码 / 找回密码邮件由 AccountService 自己拼，这里只放提醒和房态通知两类。
 */
public final class MailTemplates {

    public static final String REMINDER_PREFIX = "[Check-in reminder]";
    public static final String ROOM_CHANGE_PREFIX = "[Room change notice]";

    private MailTemplates() {
    }

    /** 一封邮件：标题 + 纯文本正文。 */
    public record Mail(String subject, String body) {
    }

    /** FR-04：入住前 1 天提醒。 */
    public static Mail reminder(String guestName, String bookingNo, String roomType,
                                LocalDate checkIn, LocalDate checkOut, int roomCount) {
        String subject = REMINDER_PREFIX + " Your booking " + bookingNo + " checks in tomorrow";
        String body = "Dear " + name(guestName) + ",\n\n"
                + "This is a reminder that your stay at Holiday Resort begins tomorrow.\n\n"
                + "Booking number: " + bookingNo + "\n"
                + "Room type: " + roomType + " x " + roomCount + (roomCount == 1 ? " room" : " rooms") + "\n"
                + "Check-in: " + checkIn + "\n"
                + "Check-out: " + checkOut + "\n\n"
                + "If your plans have changed, you can cancel the booking under \"My bookings\" on our website.\n"
                + "We look forward to welcoming you.\n\n"
                + "Holiday Resort";
        return new Mail(subject, body);
    }

    /** FR-07：已预订的房间在某天变为不可用。 */
    public static Mail roomChange(String guestName, String bookingNo, String roomNumber, LocalDate date) {
        String subject = ROOM_CHANGE_PREFIX + " Room for booking " + bookingNo + " is unavailable on " + date;
        String body = "Dear " + name(guestName) + ",\n\n"
                + "We are sorry to let you know that room " + roomNumber + " in your booking " + bookingNo
                + " is no longer available on " + date + " due to a change at the resort.\n\n"
                + "Our staff will contact you shortly to arrange another room or a refund.\n"
                + "We apologise for the inconvenience.\n\n"
                + "Holiday Resort";
        return new Mail(subject, body);
    }

    private static String name(String guestName) {
        return guestName == null || guestName.isBlank() ? "Guest" : guestName;
    }
}
