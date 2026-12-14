package com.resort.shared;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝 {@code out_trade_no} 的生成与解析。
 *
 * <p>为什么需要前缀：我们原本直接把 {@code paymentId} 当 {@code out_trade_no}。
 * 这在生产环境没问题（数据库自增永不重置），但 demo 用内存库，每次重启自增从 1 重新开始，
 * 于是同一个 {@code paymentId} 会对应到沙箱里一笔**早已支付**的历史交易。
 * 结果是收银台直接返回 {@code TRADE_HAS_SUCCESS}，会员被"免费"开通（2026-12-14 实测）。
 *
 * <p>解法：给 {@code out_trade_no} 加一段可配置前缀（如 {@code t1-21}），
 * 生产留空即可，本地怎么重启都不会撞号。
 *
 * <p>解析时不依赖前缀内容，只取**末尾连续数字**：这样新旧格式都能读，
 * 回调入口也不必再注入一遍配置。
 */
public final class OutTradeNo {

    private static final Pattern TRAILING_DIGITS = Pattern.compile("(\\d+)$");

    private OutTradeNo() {
    }

    /** 生成：前缀 + paymentId；prefix 为 null 或空时等价于原来的纯数字。 */
    public static String format(String prefix, int paymentId) {
        return (prefix == null ? "" : prefix) + paymentId;
    }

    /**
     * 解析：取末尾连续数字作为 paymentId。
     * 无法解析（null、空、末尾没有数字）时返回 null，调用方按"本站没有这笔"处理。
     */
    public static Integer parse(String outTradeNo) {
        if (outTradeNo == null || outTradeNo.isBlank()) {
            return null;
        }
        Matcher matcher = TRAILING_DIGITS.matcher(outTradeNo.trim());
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.valueOf(matcher.group(1));
        } catch (NumberFormatException e) {
            return null;   // 超出 int 范围
        }
    }
}
