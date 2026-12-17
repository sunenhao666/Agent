package com.agentguard.domain.dto;

import java.util.List;

/**
 * 仪表盘聚合数据。
 */
public record DashboardVO(
        long totalCalls,
        long allowedCalls,
        long deniedCalls,
        double denyRate,
        Double avgLatencyMs,
        Long p95LatencyMs,
        long agentCount,
        long activeCredentialCount,
        long resourceCount,
        long enabledPolicyCount,
        long openRiskEvents,
        List<TrendPoint> trend,
        List<NameCount> topAgents,
        List<NameCount> topResources,
        List<NameCount> blockedReasons
) {
    public record TrendPoint(String time, long total, long denied) {
    }

    public record NameCount(String name, long count) {
    }
}
