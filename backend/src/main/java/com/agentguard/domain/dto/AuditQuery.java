package com.agentguard.domain.dto;

import com.agentguard.domain.enums.Decision;

import java.time.Instant;

/**
 * 审计查询条件（由 Controller 装配）。
 */
public record AuditQuery(
        Long agentId,
        String resourceCode,
        Decision decision,
        String keyword,
        Instant from,
        Instant to,
        int page,
        int size
) {
    public static AuditQuery of(Long agentId, String resourceCode, Decision decision, String keyword,
                                Instant from, Instant to, int page, int size) {
        return new AuditQuery(agentId, resourceCode, decision, keyword, from, to,
                Math.max(page, 1), Math.min(Math.max(size, 1), 200));
    }
}
