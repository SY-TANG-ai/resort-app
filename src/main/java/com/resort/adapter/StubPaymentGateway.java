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
}
