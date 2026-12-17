package com.agentguard.domain.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * OAuth2 client_credentials 换取短期访问令牌的请求。
 */
public record TokenRequest(
        @NotBlank(message = "grant_type 不能为空") String grant_type,
        @NotBlank(message = "client_id 不能为空") String client_id,
        @NotBlank(message = "client_secret 不能为空") String client_secret,
        /** 可选：申请的作用域，必须是凭据已授权范围的子集 */
        String scope
) {
}
