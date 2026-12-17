package com.agentguard.common;

import lombok.Getter;

import java.time.Instant;

/**
 * 统一响应体。管理台接口全部返回这个结构。
 */
@Getter
public class ApiResponse<T> {

    private final int code;
    private final String message;
    private final T data;
    private final Instant timestamp;

    private ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.timestamp = Instant.now();
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(ErrorCode.SUCCESS.getBizCode(), "ok", data);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(ErrorCode.SUCCESS.getBizCode(), "ok", null);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message) {
        return new ApiResponse<>(errorCode.getBizCode(),
                message == null ? errorCode.getDefaultMessage() : message, null);
    }
}
