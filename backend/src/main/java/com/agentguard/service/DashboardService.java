package com.agentguard.service;

import com.agentguard.domain.dto.DashboardVO;
import com.agentguard.domain.entity.AuditLog;
import com.agentguard.domain.enums.Decision;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.AuditLogRepository;
import com.agentguard.repository.ToolResourceRepository;
import com.agentguard.risk.RiskService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仪表盘聚合：把审计数据按小时分桶，输出趋势与 Top 排行。
 *
 * <p>趋势聚合在 Java 侧完成（只取时间戳 + 决策），避免依赖具体数据库的日期函数，
 * 换 MySQL / PostgreSQL 都不用改 SQL。
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private static final DateTimeFormatter HOUR_FMT =
            DateTimeFormatter.ofPattern("MM-dd HH:00").withZone(ZoneId.of("Asia/Shanghai"));

    private final AuditLogRepository auditLogRepository;
    private final AgentRepository agentRepository;
    private final ToolResourceRepository resourceRepository;
    private final CredentialService credentialService;
    private final PolicyService policyService;
    private final RiskService riskService;

    @Transactional(readOnly = true)
    public DashboardVO overview(int hours) {
        int range = Math.max(1, Math.min(hours, 168));
        Instant now = Instant.now();
        Instant since = now.minus(Duration.ofHours(range));

        List<AuditLog> logs = auditLogRepository.findAll(
                (root, cq, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), since));

        long total = logs.size();
        long denied = logs.stream().filter(l -> l.getDecision() == Decision.DENY).count();
        List<Long> latencies = logs.stream()
                .filter(l -> l.getLatencyMs() != null)
                .map(AuditLog::getLatencyMs)
                .toList();
        Double avg = latencies.isEmpty() ? null : latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        Long p95 = AuditService.percentile95(latencies);

        Map<String, long[]> buckets = new LinkedHashMap<>();
        Instant cursor = since.truncatedTo(ChronoUnit.HOURS);
        while (!cursor.isAfter(now)) {
            buckets.put(HOUR_FMT.format(cursor), new long[]{0, 0});
            cursor = cursor.plus(1, ChronoUnit.HOURS);
        }
        for (AuditLog log : logs) {
            if (log.getCreatedAt() == null) {
                continue;
            }
            String key = HOUR_FMT.format(log.getCreatedAt().truncatedTo(ChronoUnit.HOURS));
            long[] counter = buckets.computeIfAbsent(key, k -> new long[]{0, 0});
            counter[0]++;
            if (log.getDecision() == Decision.DENY) {
                counter[1]++;
            }
        }
        List<DashboardVO.TrendPoint> trend = new ArrayList<>();
        buckets.forEach((time, counter) ->
                trend.add(new DashboardVO.TrendPoint(time, counter[0], counter[1])));

        double denyRate = total == 0 ? 0 : Math.round(denied * 1000.0 / total) / 10.0;

        return new DashboardVO(
                total,
                total - denied,
                denied,
                denyRate,
                avg,
                p95,
                agentRepository.count(),
                credentialService.countActive(),
                resourceRepository.count(),
                policyService.countEnabled(),
                riskService.countOpen(),
                trend,
                topAgents(since),
                topResources(since),
                blockedReasons(since)
        );
    }

    private List<DashboardVO.NameCount> topAgents(Instant since) {
        return auditLogRepository.topAgentsSince(since).stream()
                .limit(5)
                .map(row -> new DashboardVO.NameCount(String.valueOf(row[0]), toLong(row[1])))
                .toList();
    }

    private List<DashboardVO.NameCount> topResources(Instant since) {
        return auditLogRepository.topResourcesSince(since).stream()
                .limit(5)
                .map(row -> new DashboardVO.NameCount(String.valueOf(row[0]), toLong(row[1])))
                .toList();
    }

    private List<DashboardVO.NameCount> blockedReasons(Instant since) {
        return auditLogRepository.blockedReasonsSince(since).stream()
                .limit(5)
                .map(row -> new DashboardVO.NameCount(String.valueOf(row[0]), toLong(row[1])))
                .toList();
    }

    private static long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}
