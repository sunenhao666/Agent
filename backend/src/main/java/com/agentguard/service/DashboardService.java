package com.agentguard.service;

import com.agentguard.domain.dto.DashboardVO;
import com.agentguard.domain.enums.Decision;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.AuditLogRepository;
import com.agentguard.repository.ToolResourceRepository;
import com.agentguard.risk.RiskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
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
@Slf4j
public class DashboardService {

    private final AuditLogRepository auditLogRepository;
    private final AgentRepository agentRepository;
    private final ToolResourceRepository resourceRepository;
    private final CredentialService credentialService;
    private final PolicyService policyService;
    private final RiskService riskService;
    private final com.agentguard.config.AgentGuardProperties properties;

    /** 趋势图按小时分桶的键格式，时区取配置（默认 Asia/Shanghai），不写死 */
    private DateTimeFormatter hourFmt;

    @jakarta.annotation.PostConstruct
    void initFormatter() {
        hourFmt = DateTimeFormatter.ofPattern("MM-dd HH:00")
                .withZone(ZoneId.of(properties.getPolicy().getZoneId()));
    }

    @Transactional(readOnly = true)
    public DashboardVO overview(int hours) {
        int range = Math.max(1, Math.min(hours, 168));
        Instant now = Instant.now();
        Instant since = now.minus(Duration.ofHours(range));

        // 只投影"时间 + 决策"两列：趋势聚合在 Java 侧做（不依赖具体数据库的日期函数），
        // 同时避免把整行审计实体（含请求/响应摘要）全部读进内存。
        List<Object[]> rows = auditLogRepository.findDecisionTimestampsSince(since);
        long total = rows.size();
        long denied = rows.stream().filter(row -> row[1] == Decision.DENY).count();

        List<Long> latencies = auditLogRepository.findLatenciesSince(since,
                PageRequest.of(0, AuditService.MAX_LATENCY_SAMPLES));
        if (latencies.size() >= AuditService.MAX_LATENCY_SAMPLES) {
            log.warn("仪表盘 P95 采样达到上限 {} 条，结果为近似值", AuditService.MAX_LATENCY_SAMPLES);
        }
        Double avg = latencies.isEmpty() ? null : latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        Long p95 = AuditService.percentile95(latencies);

        Map<String, long[]> buckets = new LinkedHashMap<>();
        Instant cursor = since.truncatedTo(ChronoUnit.HOURS);
        while (!cursor.isAfter(now)) {
            buckets.put(hourFmt.format(cursor), new long[]{0, 0});
            cursor = cursor.plus(1, ChronoUnit.HOURS);
        }
        for (Object[] row : rows) {
            Instant createdAt = (Instant) row[0];
            if (createdAt == null) {
                continue;
            }
            String key = hourFmt.format(createdAt.truncatedTo(ChronoUnit.HOURS));
            long[] counter = buckets.computeIfAbsent(key, k -> new long[]{0, 0});
            counter[0]++;
            if (row[1] == Decision.DENY) {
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
