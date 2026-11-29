package com.resort.member;

/**
 * 会员时长档位。RS v2.0 与 DS 都没有规定时长，「30 天 / 365 天两档」是 2026-11-29 组内补充的口径，
 * 因此单独建一个枚举，把「档位 → 天数」的映射收在一处，Service 里不再出现魔法数字。
 *
 * 字面量与契约 §1.4 保持一致：全大写、大小写敏感。
 */
public enum MembershipPlan {

    /** 月卡：30 天。 */
    MONTH(30),
    /** 年卡：365 天。 */
    YEAR(365);

    private final int days;

    MembershipPlan(int days) {
        this.days = days;
    }

    public int days() {
        return days;
    }

    /** 字面量 → 档位；非法值抛 IllegalArgumentException（DTO 的 @Pattern 已在 HTTP 边界拦过）。 */
    public static MembershipPlan from(String literal) {
        for (MembershipPlan plan : values()) {
            if (plan.name().equals(literal)) {
                return plan;
            }
        }
        throw new IllegalArgumentException("未知会员档位：" + literal);
    }
}
