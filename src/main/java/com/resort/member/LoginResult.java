package com.resort.member;

import java.time.LocalDate;

/**
 * 登录结果：会员 ID、当前是否有效会员、到期日和密码重置提示标志。
 * 对应开发指南 §2.3「login 返回 member ID、会员状态和 resetOffered」。
 *
 * 为什么不直接返回 Member：C-02 的成功响应只需要这些字段，
 * 返回实体容易让人顺手把 passwordHash 序列化出去（NFR-03）。
 * 失败响应走 S3 envelope、data 恒为 null，装不下 resetOffered，
 * 因此第 5 次起的提示写在错误消息里（见 MemberService.failureMessage）。
 */
public record LoginResult(int memberId, boolean active, boolean resetOffered, LocalDate expiryDate) {
    public LoginResult(int memberId, boolean active, boolean resetOffered) {
        this(memberId, active, resetOffered, null);
    }
}
