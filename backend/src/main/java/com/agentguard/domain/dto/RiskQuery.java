package com.agentguard.domain.dto;

import com.agentguard.domain.enums.RiskEventStatus;

import java.time.Instant;

public record RiskQuery(
        Long agentId,
        String ruleCode,
        RiskEventStatus status,
        Instant from,
        Instant to,
        int page,
        int size
) {
    public static RiskQuery of(Long agentId, String ruleCode, RiskEventStatus status,
                               Instant from, Instant to, int page, int size) {
        return new RiskQuery(agentId, ruleCode, status, from, to,
                Math.max(page, 1), Math.min(Math.max(size, 1), 200));
    }
}
