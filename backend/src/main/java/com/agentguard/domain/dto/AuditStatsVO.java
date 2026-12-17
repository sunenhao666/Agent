package com.agentguard.domain.dto;

import java.util.List;

/**
 * 审计统计（仪表盘用）。
 */
public record AuditStatsVO(
        long total,
        long allowed,
        long denied,
        double denyRate,
        Double avgLatencyMs,
        Long p95LatencyMs,
        List<NameCount> topAgents,
        List<NameCount> topResources,
        List<NameCount> blockedReasons
) {
    public record NameCount(String name, long count) {
    }
}
