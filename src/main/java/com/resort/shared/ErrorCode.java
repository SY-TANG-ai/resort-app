package com.resort.shared;

/**
 * 全部业务错误码，与 api-contract.md §1.6 逐字一致。
 * 新增错误码时同时改契约，并在群里说一声。
 */
public enum ErrorCode {
    AMOUNT_MISMATCH("提交金额与订单总额不符"),
    INVALID_PAYMENT_METHOD("支付方式不在 Q6 白名单"),
    ROOM_UNAVAILABLE("下单时房晚冲突"),
    BOOKING_NOT_FOUND("订单号不存在"),
    MEMBER_NOT_FOUND("会员 ID 不存在"),
    DUPLICATE_EMAIL("邮箱已注册"),
    INVALID_CREDENTIALS("账号或密码错误"),
    NOT_LOGGED_IN("请先登录会员账号"),
    NOT_STAFF("需要管理员登录"),
    ROOM_CONFLICT("房态变更影响其他订单"),
    CONFIRMATION_REQUIRED("需带 confirmed=true 才生效"),
    PAYMENT_NOT_FOUND("支付记录不存在"),
    REFUND_NOT_ALLOWED("不满足退款条件"),
    BOOKING_NOT_CANCELLABLE("当前状态不允许取消"),
    VALIDATION_ERROR("请求参数不正确，请检查后重新提交"),
    NOT_FOUND("请求的地址不存在"),
    METHOD_NOT_ALLOWED("请求方式不正确"),
    INTERNAL_ERROR("系统暂时出错，请稍后重试");

    private final String defaultMessage;

    ErrorCode(String defaultMessage) {
        this.defaultMessage = defaultMessage;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
