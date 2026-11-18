package com.resort.shared;

/**
 * 统一响应 envelope：恒三字段（api-contract.md §1.2）。
 * 成功时 error 恒为 null，失败时 data 恒为 null；前端不需要判断字段在不在。
 * 泛型 T 在空壳阶段统一传 Object（Service 返回 Map 或 List<Map>）。
 */
public class ApiResponse<T> {

    private boolean ok;
    private T data;
    private ErrorInfo error;

    public ApiResponse() {
    }

    public ApiResponse(boolean ok, T data, ErrorInfo error) {
        this.ok = ok;
        this.data = data;
        this.error = error;
    }

    /** S1 成功有数据 / S2 成功但空（传空集合即可）。 */
    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<T>(true, data, null);
    }

    /** S3 业务失败，HTTP 状态仍是 200。 */
    public static <T> ApiResponse<T> fail(ErrorCode code, String message) {
        return new ApiResponse<T>(false, null, new ErrorInfo(code.name(), message));
    }

    /** S3 业务失败，使用错误码自带的标准文案。 */
    public static <T> ApiResponse<T> fail(ErrorCode code) {
        return fail(code, code.getDefaultMessage());
    }

    public boolean isOk() {
        return ok;
    }

    public T getData() {
        return data;
    }

    public ErrorInfo getError() {
        return error;
    }

    public void setOk(boolean ok) {
        this.ok = ok;
    }

    public void setData(T data) {
        this.data = data;
    }

    public void setError(ErrorInfo error) {
        this.error = error;
    }
}
