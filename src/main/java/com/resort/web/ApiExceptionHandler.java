package com.resort.web;

import com.resort.shared.ApiException;
import com.resort.shared.ApiResponse;
import com.resort.shared.ErrorCode;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * JSON 边界：任何异常都转成同一个三字段 envelope（契约 §1.2）。
 * 业务失败一律 HTTP 200 + ok=false；不要用 4xx 表达「无房 / 金额不符」。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ApiResponse<Object> handleBusiness(ApiException e) {
        return ApiResponse.fail(e.getCode(), e.getMessage());
    }

    /** Q6 的 Payment.processPayment() 抛 IllegalArgumentException，统一映射成 VALIDATION_ERROR。 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Object> handleIllegalArgument(IllegalArgumentException e) {
        return ApiResponse.fail(ErrorCode.VALIDATION_ERROR, e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ApiResponse<Object> handleUnexpected(Exception e) {
        return ApiResponse.fail(ErrorCode.INTERNAL_ERROR, e.getMessage());
    }
}
