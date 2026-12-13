package com.resort.shared;

/**
 * 个人资料字段的格式约束，供 HTTP 边界的 {@code @Pattern} 复用。
 *
 * 为什么放在 shared：入住人资料在三个入口都会被提交（下单 C-09、账号常用入住人 C-33、
 * 旧会员注册），如果每个 DTO 各写一份正则，迟早会写歪。这里只放常量，不含逻辑。
 *
 * 证件号的规则刻意保持宽松：项目既有的展示与测试数据形如 {@code DEMO-ID-101}、
 * {@code ID-2024141520286}、{@code ACCOUNT-TEST-ID}，收紧到中国大陆身份证 18 位
 * 会把这些数据全部判为非法。当前规则只排除明显无效的输入（空、纯符号、超长、
 * 含空格或中文），如需真正的身份证校验，替换本常量即可，无需改各个 DTO。
 */
public final class FieldPatterns {

    /** 中国大陆手机号：11 位，1 开头，第二位 3-9。 */
    public static final String PHONE = "^1[3-9]\\d{9}$";

    /** 证件号：4-40 位，仅字母、数字与连字符，且首字符不能是连字符。 */
    public static final String IDENTITY_NUMBER = "^[A-Za-z0-9][A-Za-z0-9-]{3,39}$";

    private FieldPatterns() {
    }
}
