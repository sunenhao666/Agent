package com.agentguard.domain.dto;

import com.agentguard.domain.entity.RiskEvent;
import com.agentguard.domain.enums.RiskEventStatus;
import com.agentguard.domain.enums.RiskLevel;

import java.time.Instant;

public record RiskEventVO(
        Long id,
        Long agentId,
        String agentName,
        String ruleCode,
        RiskLevel riskLevel,
        String title,
        String detail,
        String requestId,
        String resourceCode,
        RiskEventStatus status,
        Instant createdAt
) {
    public static RiskEventVO from(RiskEvent e) {
        return new RiskEventVO(e.getId(), e.getAgentId(), e.getAgentName(), e.getRuleCode(), e.getRiskLevel(),
                e.getTitle(), e.getDetail(), e.getRequestId(), e.getResourceCode(), e.getStatus(), e.getCreatedAt());
    }
}
