package com.agentguard.service;

import com.agentguard.common.JsonUtils;
import com.agentguard.common.PageResult;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.AuditLogVO;
import com.agentguard.domain.dto.AuditQuery;
import com.agentguard.domain.dto.AuditStatsVO;
import com.agentguard.domain.entity.AuditLog;
import com.agentguard.domain.enums.Decision;
import com.agentguard.gateway.AgentContext;
import com.agentguard.repository.AuditLogRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 审计服务。
 *
 * <p>写入走 @Async 独立线程池：网关主链路不等待落库。
 * 生产环境会进一步把审计事件投递到 Kafka，再由消费者批量入库 + 归档到对象存储，
 * 避免审计表无限膨胀影响在线查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;
    private final AgentGuardProperties properties;

    @Async("auditExecutor")
    @Transactional
    public void record(AgentContext ctx) {
        try {
            AuditLog logEntity = new AuditLog();
            logEntity.setRequestId(ctx.getRequestId());
            logEntity.setAgentId(ctx.getAgent() == null ? null : ctx.getAgent().getId());
            logEntity.setAgentName(ctx.getAgent() == null ? null : ctx.getAgent().getName());
            logEntity.setCredentialId(ctx.getCredential() == null ? null : ctx.getCredential().getId());
            logEntity.setKeyId(ctx.getKeyId());
            logEntity.setResourceCode(ctx.getResourceCode());
            logEntity.setAction("invoke");
            logEntity.setHttpMethod(ctx.getMethod());
            logEntity.setPath(ctx.getPath());
            logEntity.setClientIp(ctx.getClientIp());
            logEntity.setDecision(ctx.getDecision());
            logEntity.setBlockedBy(ctx.getBlockedBy());
            logEntity.setDenyReason(JsonUtils.truncate(ctx.getDenyReason(), 500));
            logEntity.setMatchedPolicyIds(ctx.getMatchedPolicyIds() == null || ctx.getMatchedPolicyIds().isEmpty()
                    ? null : String.join(",", ctx.getMatchedPolicyIds().stream().map(String::valueOf).toList()));
            logEntity.setRiskLevel(ctx.getRiskLevel());
            logEntity.setRiskRules(ctx.getRiskRules() == null || ctx.getRiskRules().isEmpty()
                    ? null : String.join(",", ctx.getRiskRules()));
            logEntity.setStatusCode(ctx.getResponseStatus());
            logEntity.setLatencyMs(ctx.elapsedMillis());
            logEntity.setReqSize(ctx.getBody() == null ? 0 : ctx.getBody().length());
            logEntity.setRespSize(ctx.getResponseBody() == null ? 0 : ctx.getResponseBody().length());
            int max = properties.getGateway().getSummaryMaxLength();
            logEntity.setReqSummary(JsonUtils.truncate(ctx.getBody(), max));
            logEntity.setRespSummary(JsonUtils.truncate(ctx.getResponseBody(), max));
            logEntity.setCreatedAt(Instant.now());
            auditLogRepository.save(logEntity);
        } catch (Exception e) {
            // 审计失败不能影响业务，但必须留下痕迹
            log.error("写审计日志失败，requestId={}", ctx.getRequestId(), e);
        }
    }

    @Transactional(readOnly = true)
    public PageResult<AuditLogVO> query(AuditQuery query) {
        Specification<AuditLog> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (query.agentId() != null) {
                predicates.add(cb.equal(root.get("agentId"), query.agentId()));
            }
            if (StringUtils.hasText(query.resourceCode())) {
                predicates.add(cb.equal(root.get("resourceCode"), query.resourceCode()));
            }
            if (query.decision() != null) {
                predicates.add(cb.equal(root.get("decision"), query.decision()));
            }
            if (StringUtils.hasText(query.keyword())) {
                String like = "%" + query.keyword().trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(cb.coalesce(root.get("requestId"), "")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("agentName"), "")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("path"), "")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("denyReason"), "")), like)));
            }
            if (query.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), query.to()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<AuditLog> page = auditLogRepository.findAll(spec,
                PageRequest.of(query.page() - 1, query.size(), Sort.by(Sort.Direction.DESC, "createdAt")));
        return PageResult.of(page.getContent().stream().map(AuditLogVO::from).toList(),
                page.getTotalElements(), query.page(), query.size());
    }

    @Transactional(readOnly = true)
    public AuditStatsVO stats(int hours) {
        Instant since = Instant.now().minus(Duration.ofHours(Math.max(hours, 1)));
        long total = auditLogRepository.countByCreatedAtAfter(since);
        long denied = auditLogRepository.countByCreatedAtAfterAndDecision(since, Decision.DENY);
        long allowed = total - denied;

        List<Long> latencies = auditLogRepository.findLatenciesSince(since);
        Double avg = latencies.isEmpty() ? null
                : latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        Long p95 = percentile95(latencies);

        List<AuditStatsVO.NameCount> topAgents = auditLogRepository.topAgentsSince(since).stream()
                .limit(5).map(row -> new AuditStatsVO.NameCount(String.valueOf(row[0]), toLong(row[1]))).toList();
        List<AuditStatsVO.NameCount> topResources = auditLogRepository.topResourcesSince(since).stream()
                .limit(5).map(row -> new AuditStatsVO.NameCount(String.valueOf(row[0]), toLong(row[1]))).toList();
        List<AuditStatsVO.NameCount> blocked = auditLogRepository.blockedReasonsSince(since).stream()
                .limit(5).map(row -> new AuditStatsVO.NameCount(String.valueOf(row[0]), toLong(row[1]))).toList();

        double denyRate = total == 0 ? 0 : Math.round(denied * 1000.0 / total) / 10.0;
        return new AuditStatsVO(total, allowed, denied, denyRate, avg, p95, topAgents, topResources, blocked);
    }

    /** P95 延迟：排序后取第 95 百分位 */
    public static Long percentile95(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(sorted.size() * 0.95) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}
