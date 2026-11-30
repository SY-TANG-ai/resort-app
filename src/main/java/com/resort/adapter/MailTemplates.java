package com.resort.adapter;

import java.time.LocalDate;

/**
 * 系统发出的邮件模板（Owner：成员 3）。每类邮件的标题前缀不同，收件人和日志里一眼能分清。
 * 注册确认 / 重置密码的正文由成员 1 的 MemberService 自己拼，这里只放提醒和房态通知两类。
 */
public final class MailTemplates {

    public static final String REMINDER_PREFIX = "[入住提醒]";
    public static final String ROOM_CHANGE_PREFIX = "[房态变更通知]";

    private MailTemplates() {
    }

    /** 一封邮件：标题 + 纯文本正文。 */
    public record Mail(String subject, String body) {
    }

    /** FR-04：入住前 1 天提醒。 */
    public static Mail reminder(String guestName, String bookingNo, String roomType,
                                LocalDate checkIn, LocalDate checkOut, int roomCount) {
        String subject = REMINDER_PREFIX + " 您的订单 " + bookingNo + " 明天入住";
        String body = name(guestName) + "，您好：\n\n"
                + "提醒您，您在 Holiday Resort 的预订将于明天入住。\n"
                + "订单号：" + bookingNo + "\n"
                + "房型：" + roomType + " × " + roomCount + " 间\n"
                + "入住日期：" + checkIn + "\n"
                + "退房日期：" + checkOut + "\n\n"
                + "如需取消，请在网站「我的订单」中输入订单号和证件号操作。\n"
                + "期待您的光临！";
        return new Mail(subject, body);
    }

    /** FR-07：已预订的房间在某天变为不可用。 */
    public static Mail roomChange(String guestName, String bookingNo, String roomNumber, LocalDate date) {
        String subject = ROOM_CHANGE_PREFIX + " 订单 " + bookingNo + " 的房间在 " + date + " 不可用";
        String body = name(guestName) + "，您好：\n\n"
                + "很抱歉，由于度假村的安排，您订单 " + bookingNo + " 中的房间 " + roomNumber
                + " 在 " + date + " 这一天已无法提供。\n"
                + "我们的工作人员会尽快与您联系，协助您更换房间或办理退款。\n"
                + "给您带来不便，敬请谅解。";
        return new Mail(subject, body);
    }

    private static String name(String guestName) {
        return guestName == null || guestName.isBlank() ? "尊敬的客人" : guestName;
    }
}
