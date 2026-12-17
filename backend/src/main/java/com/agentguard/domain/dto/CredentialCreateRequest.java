package com.agentguard.domain.dto;

import jakarta.validation.constraints.NotBlank;

public record CredentialCreateRequest(
        @NotBlank(message = "授权范围不能为空") String scopes,
        String description,
        /** 过期天数，null 表示长期有效 */
        Integer expiresInDays
) {
}
