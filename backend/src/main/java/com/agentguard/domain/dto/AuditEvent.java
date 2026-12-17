package com.agentguard.domain.dto;

import com.agentguard.common.JsonUtils;
import com.agentguard.gateway.AgentContext;

import java.time.Instant;

/**
 * 审计事件：网关主链路产出的"审计事实"，与存储实现解耦。
 *
 * <p>字段全部用基础类型（枚举转成名字、时间转成 ISO 字符串），
 * 这样无论走线程池直写、还是投递 Kafka 再反序列化，都不会因为类型信息丢失而失败。
 */
public record AuditEvent(
        String requestId,
        Long agentId,
        String agentName,
        Long credentialId,
        String keyId,
        String resourceCode,
        String action,
        String httpMethod,
        String path,
        String clientIp,
        String decision,
        String blockedBy,
        String denyReason,
        String matchedPolicyIds,
        String riskLevel,
        String riskRules,
        Integer statusCode,
        Long latencyMs,
        Integer reqSize,
        Integer respSize,
        String reqSummary,
        String respSummary,
        String createdAt
) {

    public static AuditEvent from(AgentContext ctx, int summaryMaxLength) {
        return new AuditEvent(
                ctx.getRequestId(),
                ctx.getAgent() == null ? null : ctx.getAgent().getId(),
                ctx.getAgent() == null ? null : ctx.getAgent().getName(),
                ctx.getCredential() == null ? null : ctx.getCredential().getId(),
                ctx.getKeyId(),
                ctx.getResourceCode(),
                "invoke",
                ctx.getMethod(),
                ctx.getPath(),
                ctx.getClientIp(),
                ctx.getDecision() == null ? null : ctx.getDecision().name(),
                ctx.getBlockedBy(),
                JsonUtils.truncate(ctx.getDenyReason(), 500),
                ctx.getMatchedPolicyIds() == null || ctx.getMatchedPolicyIds().isEmpty()
                        ? null : String.join(",", ctx.getMatchedPolicyIds().stream().map(String::valueOf).toList()),
                ctx.getRiskLevel() == null ? null : ctx.getRiskLevel().name(),
                ctx.getRiskRules() == null || ctx.getRiskRules().isEmpty()
                        ? null : String.join(",", ctx.getRiskRules()),
                ctx.getResponseStatus(),
                ctx.elapsedMillis(),
                ctx.getBody() == null ? 0 : ctx.getBody().length(),
                ctx.getResponseBody() == null ? 0 : ctx.getResponseBody().length(),
                JsonUtils.truncate(ctx.getBody(), summaryMaxLength),
                JsonUtils.truncate(ctx.getResponseBody(), summaryMaxLength),
                Instant.now().toString()
        );
    }
}
