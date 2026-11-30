package com.resort.adapter;

/**
 * 全系统唯一发信通道（Owner：成员 3）：注册确认 / 重置密码（member）、入住提醒（booking）、
 * FR-07 房态变更通知（admin）都走它。
 *
 * 实现按 profile 选择：cloud = {@link DirectMailSender}（阿里云 DirectMail），其余 = {@link StubMailSender}（写日志）。
 *
 * 约定：send 不抛异常，用返回值说明结果——true = 服务商已接收这封信，false = 没发出去
 * （地址无效、配额用完、超时、服务商拒绝……）。要不要记 FAILED、要不要重试由调用方决定。
 */
public interface MailSender {

    boolean send(String to, String subject, String body);
}
