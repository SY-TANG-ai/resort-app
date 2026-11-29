package com.resort.web;

import com.resort.shared.ApiException;
import com.resort.shared.ApiResponse;
import com.resort.shared.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Objects;

/**
 * JSON 边界：任何异常都转成同一个三字段 envelope（契约 §1.2）。HTTP 状态码按契约 §1.1：
 * 业务失败 200；参数不对 400；地址不存在 404；请求方式不对 405；系统异常 500。
 * 给用户的 message 不带 Java 内部报错原文，原文只写日志。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** 业务失败（无房、金额不符……）：HTTP 200；只有 VALIDATION_ERROR 用 400。 */
    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiResponse<Object>> handleBusiness(ApiException e) {
        HttpStatus status = e.getCode() == ErrorCode.VALIDATION_ERROR ? HttpStatus.BAD_REQUEST : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.fail(e.getCode(), e.getMessage()));
    }

    /** 请求体不是合法 JSON、参数类型不对、缺少必填参数、业务代码里的 IllegalArgumentException。 */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiResponse<Object>> handleBadRequest(Exception e) {
        log.info("bad request: {}", e.getMessage());
        return ResponseEntity.badRequest().body(ApiResponse.fail(ErrorCode.VALIDATION_ERROR));
    }

    /** @Valid 字段校验失败（如房数 < 1、状态为空）：400，取第一条字段提示给用户。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Object>> handleFieldValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(ErrorCode.VALIDATION_ERROR.getDefaultMessage());
        log.info("field validation failed: {}", message);
        return ResponseEntity.badRequest().body(ApiResponse.fail(ErrorCode.VALIDATION_ERROR, message));
    }

    /**
     * 数据库唯一键冲突的兜底：booking_night(room_id, stay_date) 是 NFR-04 的落点。
     * 正常路径由 BookingService 在事务内转成 ROOM_UNAVAILABLE；这里防的是漏网的分支，
     * 保证任何情况下都不会把 SQL 报错原文/500 抛给用户。
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Object>> handleDuplicateKey(DuplicateKeyException e) {
        log.info("duplicate key: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.OK).body(ApiResponse.fail(ErrorCode.ROOM_UNAVAILABLE));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Object>> handleNotFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(ErrorCode.NOT_FOUND));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Object>> handleWrongMethod(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(ApiResponse.fail(ErrorCode.METHOD_NOT_ALLOWED));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Object>> handleUnexpected(Exception e) {
        log.error("unexpected error", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ApiResponse.fail(ErrorCode.INTERNAL_ERROR));
    }
}
