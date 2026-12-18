package com.agentguard.domain.dto;

import com.agentguard.domain.entity.ToolResource;
import com.agentguard.domain.enums.ResourceType;
import com.agentguard.domain.enums.RiskLevel;

import java.time.Instant;
import java.util.List;

public record ResourceVO(
        Long id,
        String code,
        String name,
        ResourceType type,
        String httpMethod,
        String upstreamUrl,
        RiskLevel riskLevel,
        boolean piiMasking,
        int timeoutMs,
        int maxQps,
        boolean requireApproval,
        List<String> tags,
        String description,
        String inputSchemaJson,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt
) {
    public static ResourceVO from(ToolResource r) {
        return new ResourceVO(r.getId(), r.getCode(), r.getName(), r.getType(), r.getHttpMethod(),
                r.getUpstreamUrl(), r.getRiskLevel(), r.isPiiMasking(), r.getTimeoutMs(), r.getMaxQps(),
                r.isRequireApproval(),
                AgentVO.splitTags(r.getTags()), r.getDescription(), r.getInputSchemaJson(), r.isEnabled(),
                r.getCreatedAt(), r.getUpdatedAt());
    }
}
