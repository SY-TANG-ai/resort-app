package com.resort.adapter;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/** dev / cloud 空壳实现：两个 profile 都用它，P1 换真实实现时按 profile 注入。 */
@Service
public class StubPaymentGateway implements PaymentGateway {

    @Override
    public Object pay(Map<String, Object> request) {
        // TODO(P1): 签名请求支付宝沙箱；金额不符 / 方式非法交 Q6 Payment.processPayment() 校验
        return StubFixtures.payload("C-14");
    }

    @Override
    public Object query(int paymentId) {
        // TODO(P1): 主动查询为准。dev 没有回调；cloud 回调只触发查询，不写 processed
        return StubFixtures.payload("C-15");
    }

    /**
     * 桩验签：只有 sign=SIGN_OK 算通过，其余（含缺失、伪造、错误编码）一律不通过。
     * TODO(P1): 换成员 1 的 Alipay adapter，用支付宝公钥做 RSA2 验签，并校验 app_id / seller_id。
     */
    @Override
    public boolean verifyNotification(Map<String, String> params) {
        return params != null && "SIGN_OK".equals(params.get("sign"));
    }
}
