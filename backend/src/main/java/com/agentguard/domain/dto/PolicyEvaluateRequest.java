package com.agentguard.domain.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 策略模拟（dry-run）请求：不真正调用网关，只看策略引擎怎么判。
 */
public record PolicyEvaluateRequest(
        @NotBlank(message = "Agent 编码不能为空") String agentCode,
        @NotBlank(message = "资源编码不能为空") String resourceCode,
        String action,
        String clientIp,
        /** ISO-8601 时间，用于验证时间窗条件；为空取当前时间 */
        String at
) {
}
