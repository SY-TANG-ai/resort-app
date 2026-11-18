package com.resort.web;

import com.resort.shared.ApiException;
import com.resort.shared.ErrorCode;

/**
 * 空壳专属：?fail=<ERROR_CODE> 主动注入一次业务失败，用来验证 S3 envelope。
 * 也让 Q5 的「working / NOT working 成对截图」在开发过程中就能拍，不必等 P3 补。
 * P1 接真实逻辑后本类可删除。
 */
public final class StubGate {

    private StubGate() {
    }

    public static void failIfRequested(String code) {
        if (code == null || code.isEmpty()) {
            return;
        }
        ErrorCode parsed;
        try {
            parsed = ErrorCode.valueOf(code);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "未知错误码：" + code);
        }
        throw new ApiException(parsed, "stub 主动注入的失败：" + code);
    }
}
