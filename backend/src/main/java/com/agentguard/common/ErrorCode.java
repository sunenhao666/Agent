package com.agentguard.common;

import lombok.Getter;

/**
 * 错误码：bizCode 是业务错误码（前端判断用），httpStatus 是 HTTP 状态码。
 */
@Getter
public enum ErrorCode {

    SUCCESS(0, 200, "ok"),
    BAD_REQUEST(40001, 400, "请求参数错误"),
    UNAUTHORIZED(40101, 401, "未认证或凭据无效"),
    FORBIDDEN(40301, 403, "无权限访问"),
    NOT_FOUND(40401, 404, "资源不存在"),
    CONFLICT(40901, 409, "资源已存在或状态冲突"),
    TOO_MANY_REQUESTS(42901, 429, "请求过于频繁"),
    INTERNAL_ERROR(50001, 500, "服务器内部错误"),
    UPSTREAM_ERROR(50201, 502, "上游服务调用失败");

    private final int bizCode;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(int bizCode, int httpStatus, String defaultMessage) {
        this.bizCode = bizCode;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }
}
