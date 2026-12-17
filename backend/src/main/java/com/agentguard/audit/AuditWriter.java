package com.agentguard.audit;

import com.agentguard.domain.dto.AuditEvent;
import com.agentguard.domain.entity.AuditLog;
import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.RiskLevel;
import com.agentguard.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 审计落库：事件 -> 实体 -> 补哈希链 -> 保存。
 * 直写模式（线程池）和 Kafka 消费模式共用这一段，保证两条路径语义完全一致。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditWriter {

    private final AuditLogRepository auditLogRepository;
    private final AuditChainService auditChainService;

    @Transactional
    public AuditLog write(AuditEvent event, int chainId) {
        AuditLog entity = toEntity(event);
        auditChainService.append(entity, chainId);
        return auditLogRepository.save(entity);
    }

    /** 批量写入：同一批内按顺序推进哈希链 */
    @Transactional
    public void writeBatch(List<AuditEvent> events, int chainId) {
        for (AuditEvent event : events) {
            AuditLog entity = toEntity(event);
            auditChainService.append(entity, chainId);
            auditLogRepository.save(entity);
        }
        auditLogRepository.flush();
    }

    private static AuditLog toEntity(AuditEvent event) {
        AuditLog entity = new AuditLog();
        entity.setRequestId(event.requestId());
        entity.setAgentId(event.agentId());
        entity.setAgentName(event.agentName());
        entity.setCredentialId(event.credentialId());
        entity.setKeyId(event.keyId());
        entity.setResourceCode(event.resourceCode());
        entity.setAction(event.action());
        entity.setHttpMethod(event.httpMethod());
        entity.setPath(event.path());
        entity.setClientIp(event.clientIp());
        entity.setDecision(event.decision() == null ? null : Decision.valueOf(event.decision()));
        entity.setBlockedBy(event.blockedBy());
        entity.setDenyReason(event.denyReason());
        entity.setMatchedPolicyIds(event.matchedPolicyIds());
        entity.setRiskLevel(event.riskLevel() == null ? null : RiskLevel.valueOf(event.riskLevel()));
        entity.setRiskRules(event.riskRules());
        entity.setStatusCode(event.statusCode());
        entity.setLatencyMs(event.latencyMs());
        entity.setReqSize(event.reqSize());
        entity.setRespSize(event.respSize());
        entity.setReqSummary(event.reqSummary());
        entity.setRespSummary(event.respSummary());
        // 统一截断到毫秒：数据库的时间精度通常低于 Instant 的纳秒精度，
        // 哈希链要求"写入时算的哈希"和"读出来重算的哈希"完全一致
        entity.setCreatedAt(event.createdAt() == null
                ? Instant.now().truncatedTo(ChronoUnit.MILLIS)
                : Instant.parse(event.createdAt()).truncatedTo(ChronoUnit.MILLIS));
        return entity;
    }
}
