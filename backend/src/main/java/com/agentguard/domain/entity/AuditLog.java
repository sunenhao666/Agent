package com.agentguard.domain.entity;

import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.RiskLevel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 调用审计日志：网关每一次处理都会落一条（异步写入）。这是安全追溯与数据分析的基础。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "audit_log", indexes = {
        @Index(name = "idx_audit_agent", columnList = "agentId"),
        @Index(name = "idx_audit_created", columnList = "createdAt"),
        @Index(name = "idx_audit_decision", columnList = "decision"),
        @Index(name = "idx_audit_resource", columnList = "resourceCode"),
        @Index(name = "idx_audit_chain", columnList = "chainId,seq")
})
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 64)
    private String requestId;

    private Long agentId;

    @Column(length = 128)
    private String agentName;

    private Long credentialId;

    @Column(length = 64)
    private String keyId;

    @Column(length = 64)
    private String resourceCode;

    @Column(length = 32)
    private String action;

    @Column(length = 16)
    private String httpMethod;

    @Column(length = 512)
    private String path;

    @Column(length = 64)
    private String clientIp;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Decision decision;

    /** 拦截原因：策略拒绝 / 鉴权失败 / 限流 / 风控 */
    @Column(length = 256)
    private String blockedBy;

    @Column(length = 512)
    private String denyReason;

    @Column(length = 256)
    private String matchedPolicyIds;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private RiskLevel riskLevel;

    @Column(length = 256)
    private String riskRules;

    private Integer statusCode;

    private Long latencyMs;

    private Integer reqSize;

    private Integer respSize;

    /** 请求体摘要（截断），便于排查问题又不至于把敏感数据全量落库 */
    @Column(length = 2000)
    private String reqSummary;

    @Column(length = 2000)
    private String respSummary;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    // ---------- 哈希链字段：用于防篡改校验 ----------

    /** 链分区：同一个 Agent 的调用落在同一条链上 */
    private Integer chainId;

    /** 链内序号，从 1 递增 */
    private Long seq;

    /** 上一条记录的哈希（创世记录为 GENESIS） */
    @Column(length = 64)
    private String prevHash;

    /** 本条记录的哈希：SHA-256(chainId|seq|prevHash|关键字段) */
    @Column(length = 64)
    private String hash;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
