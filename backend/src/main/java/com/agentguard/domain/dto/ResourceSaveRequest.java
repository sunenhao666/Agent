package com.agentguard.domain.dto;

import com.agentguard.domain.enums.ResourceType;
import com.agentguard.domain.enums.RiskLevel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ResourceSaveRequest(
        @NotBlank(message = "资源编码不能为空") String code,
        @NotBlank(message = "名称不能为空") String name,
        @NotNull(message = "类型不能为空") ResourceType type,
        String httpMethod,
        @NotBlank(message = "上游地址不能为空") String upstreamUrl,
        RiskLevel riskLevel,
        Boolean piiMasking,
        Integer timeoutMs,
        Integer maxQps,
        Boolean requireApproval,
        String tags,
        String description,
        /** 可选：入参 JSON Schema（MCP / LLM function calling 用），必须是合法 JSON 对象 */
        String inputSchemaJson,
        Boolean enabled
) {
}
