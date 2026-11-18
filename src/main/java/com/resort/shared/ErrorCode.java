package com.resort.shared;

/**
 * 全部业务错误码，与 api-contract.md §1.6 逐字一致。
 * tools/verify_contract.py 会拿契约表来比对这里的常量名，新增必须同时改契约。
 */
public enum ErrorCode {
    AMOUNT_MISMATCH("提交金额与订单总额不符"),
    INVALID_PAYMENT_METHOD("支付方式不在 Q6 白名单"),
    ROOM_UNAVAILABLE("下单时房晚冲突"),
    BOOKING_NOT_FOUND("订单号不存在"),
    MEMBER_NOT_FOUND("会员 ID 不存在"),
    DUPLICATE_EMAIL("邮箱已注册"),
    INVALID_CREDENTIALS("账号或密码错误"),
    MEMBERSHIP_EXPIRED("会员已过期"),
    ROOM_CONFLICT("房态变更影响其他订单"),
    CONFIRMATION_REQUIRED("需带 confirmed=true 才生效"),
    PAYMENT_NOT_FOUND("支付记录不存在"),
    REFUND_NOT_ALLOWED("不满足退款条件"),
    BOOKING_NOT_CANCELLABLE("当前状态不允许取消"),
    VALIDATION_ERROR("参数校验失败"),
    INTERNAL_ERROR("未捕获的系统异常");

    private final String defaultMessage;

    ErrorCode(String defaultMessage) {
        this.defaultMessage = defaultMessage;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
