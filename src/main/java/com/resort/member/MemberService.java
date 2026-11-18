package com.resort.member;

import com.resort.web.StubFixtures;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 空壳：方法签名按 DS v3.0 §4.2 齐备，方法体只取 StubFixtures 占位数据。
 * P1 把 Map 入参换成强类型 DTO，按 api-contract.md §1.5 / §6 的口径填实现。
 */
@Service
public class MemberService {

    /** C-01 · POST /api/members/register → MemberService.register */
    public Object register(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-01");
    }

    /** C-02 · POST /api/members/login → MemberService.login */
    public Object login(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-02");
    }

    /** C-03 · POST /api/members/password-reset → MemberService.requestPasswordReset */
    public Object resetPassword(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-03");
    }

    /** C-04 · POST /api/members/{id}/membership → MemberService.buyMembership */
    public Object buyMembership(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-04");
    }

    /** C-05 · POST /api/members/{id}/renew → MemberService.renew */
    public Object renew(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-05");
    }

    /** C-06 · GET /api/members/{id}/quote → PriceCalculator.quote */
    public Object quote(Map<String, Object> request) {
        // TODO(P1): 替换占位数据；失败路径抛 ApiException(ErrorCode.XXX)
        return StubFixtures.payload("C-06");
    }

}
