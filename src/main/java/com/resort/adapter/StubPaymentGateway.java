package com.resort.adapter;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * dev 的支付空壳：不连支付宝，不发真实网络请求。
 *
 * 开发指南 §2.3 要求「结果可配置但必须可重复」，所以这里不再从 StubFixtures 取数，
 * 而是固定返回「已支付」。真实实现（AlipayPaymentGateway，RSA2 + sandbox + timeout）
 * 属于 Stage 4 的外部集成，本阶段不做。
 *
 * verifyNotification 的判定是 dev 唯一的「验签」路径：sign=SIGN_OK 才算通过，
 * 其余（缺失、伪造、错误编码）一律不通过——C-21 的负数用例依赖这个规则。
 */
@Service
public class StubPaymentGateway implements PaymentGateway {

    /** dev 下「验签通过」的约定值。 */
    public static final String DEV_VALID_SIGN = "SIGN_OK";

    @Override
    public Object pay(Map<String, Object> request) {
        return receipt(
                request == null ? null : request.get("paymentId"),
                request == null ? null : request.get("amount"));
    }

    @Override
    public Object query(int paymentId) {
        // dev 没有回调，主动查询一律视为已支付；真实实现以支付宝返回的 trade_status 为准
        return receipt(paymentId, null);
    }

    @Override
    public boolean verifyNotification(Map<String, String> params) {
        return params != null && DEV_VALID_SIGN.equals(params.get("sign"));
    }

    private static Map<String, Object> receipt(Object paymentId, Object amount) {
        Map<String, Object> receipt = new LinkedHashMap<String, Object>();
        receipt.put("paymentId", paymentId);
        receipt.put("processed", true);
        receipt.put("amount", amount);
        return receipt;
    }
}
