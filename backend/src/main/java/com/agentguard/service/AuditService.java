package com.agentguard.service;

import com.agentguard.audit.AuditChainService;
import com.agentguard.audit.AuditSink;
import com.agentguard.common.JsonUtils;
import com.agentguard.common.PageResult;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.AuditEvent;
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
    private final AuditSink auditSink;
    private final AuditChainService auditChainService;

    /**
     * 记录一次网关调用。事件交给 {@link AuditSink}：
     * db 模式走异步线程池直写，kafka 模式投递消息队列后批量入库。
     * 无论哪种模式，主链路都不等待落库完成。
     */
    public void record(AgentContext ctx) {
        try {
            auditSink.submit(AuditEvent.from(ctx, properties.getGateway().getSummaryMaxLength()));
        } catch (Exception e) {
            // 审计失败不能影响业务，但必须留下痕迹
            log.error("提交审计事件失败，requestId={}", ctx.getRequestId(), e);
        }
    }

    /** 校验某条哈希链是否完整（防篡改检查） */
    @Transactional(readOnly = true)
    public AuditChainService.ChainVerifyResult verify(int chainId) {
        return auditChainService.verify(chainId);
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

    /** P95 采样上限：超过这个量级就不该再"全量读进内存排序"，应改用预聚合表或 OLAP */
    public static final int MAX_LATENCY_SAMPLES = 200_000;

    @Transactional(readOnly = true)
    public AuditStatsVO stats(int hours) {
        Instant since = Instant.now().minus(Duration.ofHours(Math.max(hours, 1)));
        long total = auditLogRepository.countByCreatedAtAfter(since);
        long denied = auditLogRepository.countByCreatedAtAfterAndDecision(since, Decision.DENY);
        long allowed = total - denied;

        List<Long> latencies = auditLogRepository.findLatenciesSince(since,
                PageRequest.of(0, MAX_LATENCY_SAMPLES));
        if (latencies.size() >= MAX_LATENCY_SAMPLES) {
            log.warn("P95 采样达到上限 {} 条，统计结果为近似值；审计量大的场景应改为预聚合或独立 OLAP 查询",
                    MAX_LATENCY_SAMPLES);
        }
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
