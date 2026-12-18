package com.agentguard.repository;

import com.agentguard.domain.entity.AuditLog;
import com.agentguard.domain.enums.Decision;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long>, JpaSpecificationExecutor<AuditLog> {

    long countByCreatedAtAfter(Instant since);

    long countByCreatedAtAfterAndDecision(Instant since, Decision decision);

    /** 只取时间戳，趋势聚合在 Java 侧做，避免不同数据库的日期函数差异 */
    @Query("select a.createdAt from AuditLog a where a.createdAt >= :since")
    List<Instant> findTimestampsSince(@Param("since") Instant since);

    /** 仪表盘用：只投影"时间 + 决策"两列，避免把整行实体（含摘要大字段）全部载入内存 */
    @Query("select a.createdAt, a.decision from AuditLog a where a.createdAt >= :since")
    List<Object[]> findDecisionTimestampsSince(@Param("since") Instant since);

    @Query("select a.latencyMs from AuditLog a where a.createdAt >= :since and a.latencyMs is not null")
    List<Long> findLatenciesSince(@Param("since") Instant since);

    /**
     * 同上，但带条数上限：P95 需要把样本读进内存排序，必须有硬上限，
     * 否则审计表一大就可能把堆打满。达到上限时 P95 退化为"近似值"，调用方负责告警。
     */
    @Query("select a.latencyMs from AuditLog a where a.createdAt >= :since and a.latencyMs is not null")
    List<Long> findLatenciesSince(@Param("since") Instant since, Pageable pageable);

    @Query("select a.agentName, count(a) from AuditLog a where a.createdAt >= :since and a.agentName is not null "
            + "group by a.agentName order by count(a) desc")
    List<Object[]> topAgentsSince(@Param("since") Instant since);

    @Query("select a.resourceCode, count(a) from AuditLog a where a.createdAt >= :since and a.resourceCode is not null "
            + "group by a.resourceCode order by count(a) desc")
    List<Object[]> topResourcesSince(@Param("since") Instant since);

    @Query("select a.blockedBy, count(a) from AuditLog a where a.createdAt >= :since and a.blockedBy is not null "
            + "group by a.blockedBy order by count(a) desc")
    List<Object[]> blockedReasonsSince(@Param("since") Instant since);

    // ---------- 哈希链 ----------

    java.util.Optional<AuditLog> findTopByChainIdOrderBySeqDesc(Integer chainId);

    List<AuditLog> findByChainIdOrderBySeqAsc(Integer chainId);

    long countByChainIdIsNull();
}
