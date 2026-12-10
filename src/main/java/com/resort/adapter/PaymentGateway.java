package com.resort.adapter;

import java.util.Map;

/**
 * 支付 Port。订房支付与会员费/续费共用它（DS §3.2 / §4.2）。
 * P1 接支付宝开放平台沙箱：网关 openapi-sandbox.dl.alipaydev.com/gateway.do，
 * RSA2 强制；元 → 分的换算只允许在这个实现内部发生一次，结果不回流到领域层。
 * 网关自身不写任何业务状态：付款是否成立只看 {@link #query}，退款是否落库由 Service 决定。
 */
public interface PaymentGateway {

    Object pay(Map<String, Object> request);

    Object query(int paymentId);

    /**
     * 退款（C-16 / FR-20 / DS-EXT-03）。真实实现走 `alipay.trade.refund`，
     * 失败（code≠10000）抛 {@link IllegalStateException}；调用方只在调用成功返回后才写 refund 表。
     */
    Object refund(int paymentId, int amount);

    /**
     * 支付宝异步通知验签（RSA2）。回调是唯一不经过 envelope 的入口，所以安全门只有这一道：
     * 返回 false 或抛异常都必须视为「未通过」，调用方不得继续查询或写入。
     * 真实实现在 Alipay adapter 里；桩实现按可预测规则返回，供 dev/test 构造「错签名 / 对签名」两条路径。
     */
    boolean verifyNotification(Map<String, String> params);
}
