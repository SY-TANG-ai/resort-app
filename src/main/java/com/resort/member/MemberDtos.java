package com.resort.member;

import com.resort.shared.FieldPatterns;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Member 五个端点的请求体，逐条对应 api-contract.md §4.1（C-01 ~ C-05）。
 * 校验在 HTTP 边界（@Valid）完成，Service 只接收已经通过校验的输入。
 *
 * 为什么用 Double 表示金额：契约 §4.1 说明订房和会员费的 amount 与 Q6 的 double 对应，单位「元」。
 */
public final class MemberDtos {

    private MemberDtos() {
    }

    /**
     * C-01 注册。字段全部必填。
     * 密码上限 72 是 BCrypt 的输入长度上限：超过 72 字节的部分会被静默忽略，
     * 在边界就拒绝，避免「设了 100 位密码、实际只认前 72 位」这种安全错觉。
     */
    public record RegisterRequest(
            @NotBlank @Email @Size(max = 120) String email,
            @NotBlank @Size(min = 8, max = 72, message = "密码至少 8 位") String password,
            @NotBlank @Size(max = 80) String name,
            @NotBlank @Size(max = 40)
            @Pattern(regexp = FieldPatterns.IDENTITY_NUMBER,
                    message = "证件号格式不正确：只能是 4-40 位字母、数字或连字符")
            String identityNumber,
            @NotBlank @Size(max = 30)
            @Pattern(regexp = FieldPatterns.PHONE,
                    message = "手机号格式不正确：应为 11 位中国大陆手机号")
            String phone) {
    }

    /** C-02 登录。 */
    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password) {
    }

    /** C-03 重置密码：只需邮箱，临时密码由服务端生成后邮件发出。 */
    public record PasswordResetRequest(
            @NotBlank @Email String email) {
    }

    /**
     * C-04 购买会员 / C-05 续费，两者请求体相同。
     *
     * plan：会员时长档位，MONTH=30 天 / YEAR=365 天（契约 §4.1、§1.4）。
     * 非法档位是参数问题，在边界就返回 400 VALIDATION_ERROR。
     *
     * 金额与应付额的一致性、以及 method 的 Alipay 白名单，都由 PaymentCheck -> Q6 的 Payment 判断，
     * 不在这里用 @Pattern 提前拦：否则 Wechat 会变成 400 VALIDATION_ERROR，
     * 而契约 §4 规定 C-04/C-05 的失败码是 INVALID_PAYMENT_METHOD（与 Customer 域 C-14 的处理一致）。
     */
    public record MembershipRequest(
            @NotBlank String method,
            @NotNull
            @DecimalMin(value = "0.01", message = "金额必须大于 0")
            Double amount,
            @NotBlank
            @Pattern(regexp = "MONTH|YEAR", message = "会员档位只能是 MONTH（30 天）或 YEAR（365 天）")
            String plan) {
    }
}
