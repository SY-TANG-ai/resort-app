package com.resort.shared;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link OutTradeNo} 的单元测试。
 *
 * 背景：原本 out_trade_no 就是 paymentId，demo 用内存库重启后 ID 重置，
 * 会撞上沙箱里早已支付的历史交易（2026-12-14 实测：收银台直接返回 TRADE_HAS_SUCCESS，
 * 会员被免费开通）。加前缀后新旧格式都要能解析。
 */
class OutTradeNoTest {

    @Test
    @DisplayName("空前缀：与原来的纯数字格式完全一致")
    void emptyPrefixKeepsLegacyFormat() {
        assertEquals("21", OutTradeNo.format("", 21));
        assertEquals("21", OutTradeNo.format(null, 21));
    }

    @Test
    @DisplayName("有前缀：生成时拼上，解析时只取末尾数字")
    void prefixedValueRoundTrips() {
        String value = OutTradeNo.format("t1-", 21);
        assertEquals("t1-21", value);
        assertEquals(21, OutTradeNo.parse(value));
    }

    @Test
    @DisplayName("解析兼容旧格式（回调里可能收到没有前缀的单号）")
    void parseAcceptsLegacyNumericValue() {
        assertEquals(21, OutTradeNo.parse("21"));
    }

    @Test
    @DisplayName("无法解析时返回 null，不抛异常")
    void unparsableReturnsNull() {
        assertNull(OutTradeNo.parse(null));
        assertNull(OutTradeNo.parse("   "));
        assertNull(OutTradeNo.parse("abc"));
        assertNull(OutTradeNo.parse("99999999999"));
    }
}
