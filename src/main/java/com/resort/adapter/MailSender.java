package com.resort.adapter;

/**
 * 全系统唯一发信通道：注册确认(member)、入住提醒(booking)、FR-07 房态变更通知(admin) 都走它。
 * 实现归 Member 域（阿里云 DirectMail），另两人只调接口，不各写一套发信逻辑。
 */
public interface MailSender {

    boolean send(String to, String subject, String body);
}
