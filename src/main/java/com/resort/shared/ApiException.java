package com.resort.shared;

/** 业务失败统一抛它，由 web.ApiExceptionHandler 转成 S3 envelope。 */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code, String message) {
        super(message);
        this.code = code;
    }

    public ApiException(ErrorCode code) {
        this(code, code.getDefaultMessage());
    }

    public ErrorCode getCode() {
        return code;
    }
}
