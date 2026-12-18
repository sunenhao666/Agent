package com.agentguard.domain.dto;

import com.agentguard.common.JsonUtils;
import com.agentguard.gateway.AgentContext;
import com.agentguard.risk.PiiDetector;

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
                // 审计是长期留存的数据：摘要里先脱敏再截断，避免把手机号/身份证等 PII 落进审计表。
                // 脱敏是确定性的，因此哈希链的输入也保持稳定，不影响防篡改校验。
                // 需要原文取证时，应走单独的加密留存通道，而不是让审计表承担 PII 存储。
                JsonUtils.truncate(PiiDetector.mask(ctx.getBody()), summaryMaxLength),
                JsonUtils.truncate(PiiDetector.mask(ctx.getResponseBody()), summaryMaxLength),
                Instant.now().toString()
        );
    }
}
