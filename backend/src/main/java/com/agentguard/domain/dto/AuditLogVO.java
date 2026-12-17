package com.agentguard.domain.dto;

import com.agentguard.domain.entity.AuditLog;
import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.RiskLevel;

import java.time.Instant;

public record AuditLogVO(
        Long id,
        String requestId,
        Long agentId,
        String agentName,
        String keyId,
        String resourceCode,
        String action,
        String httpMethod,
        String path,
        String clientIp,
        Decision decision,
        String blockedBy,
        String denyReason,
        String matchedPolicyIds,
        RiskLevel riskLevel,
        String riskRules,
        Integer statusCode,
        Long latencyMs,
        Integer reqSize,
        Integer respSize,
        String reqSummary,
        String respSummary,
        Instant createdAt,
        Integer chainId,
        Long seq,
        String hash
) {
    public static AuditLogVO from(AuditLog a) {
        return new AuditLogVO(a.getId(), a.getRequestId(), a.getAgentId(), a.getAgentName(), a.getKeyId(),
                a.getResourceCode(), a.getAction(), a.getHttpMethod(), a.getPath(), a.getClientIp(),
                a.getDecision(), a.getBlockedBy(), a.getDenyReason(), a.getMatchedPolicyIds(),
                a.getRiskLevel(), a.getRiskRules(), a.getStatusCode(), a.getLatencyMs(),
                a.getReqSize(), a.getRespSize(), a.getReqSummary(), a.getRespSummary(), a.getCreatedAt(),
                a.getChainId(), a.getSeq(), a.getHash());
    }
}
