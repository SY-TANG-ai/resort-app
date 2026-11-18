package com.resort.shared;

/** envelope 里的 error 对象：code 必须是 ErrorCode 的常量名，message 给人看。 */
public class ErrorInfo {

    private String code;
    private String message;

    public ErrorInfo() {
    }

    public ErrorInfo(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
