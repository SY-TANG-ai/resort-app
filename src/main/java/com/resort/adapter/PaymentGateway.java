package com.resort.adapter;

import java.util.Map;

/**
 * 支付 Port。订房支付与会员费/续费共用它（DS §3.2 / §4.2）。
 * P1 接支付宝开放平台沙箱：网关 openapi-sandbox.dl.alipaydev.com/gateway.do，
 * RSA2 强制；元 → 分的换算只允许在这个实现内部发生一次，结果不回流到领域层。
 * cloud 回调只触发主动查询，不写订单状态。
 */
public interface PaymentGateway {

    Object pay(Map<String, Object> request);

    Object query(int paymentId);
}
