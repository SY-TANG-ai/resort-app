package com.resort.member;

import com.resort.shared.Member;

/**
 * 登录结果：登录成功返回会员本身，外加一个「是否该建议重置密码」的标记。
 *
 * 为什么不是直接返回 Member：C-02 的成功响应要带 resetOffered（契约 §1.5 第 9 条），
 * 而失败响应走 S3 envelope、data 恒为 null，装不下这个标记。
 * 这是契约里一处没写清的地方，已在交接口径说明里标注，等组内确认。
 */
public record LoginResult(Member member, boolean resetOffered) {
}
