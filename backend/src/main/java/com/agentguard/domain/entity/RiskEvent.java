package com.agentguard.domain.entity;

import com.agentguard.domain.enums.RiskEventStatus;
import com.agentguard.domain.enums.RiskLevel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 风险事件：越权尝试、提示词注入、敏感参数、高频调用、自动熔断等都会在这里留痕，供安全人员处置。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "risk_event", indexes = {
        @Index(name = "idx_risk_agent", columnList = "agentId"),
        @Index(name = "idx_risk_created", columnList = "createdAt"),
        @Index(name = "idx_risk_status", columnList = "status")
})
public class RiskEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long agentId;

    @Column(length = 128)
    private String agentName;

    /** 规则编码：UNAUTHORIZED_ATTEMPT / PROMPT_INJECTION / SENSITIVE_PARAM / HIGH_FREQUENCY / AGENT_AUTO_SUSPENDED */
    @Column(length = 64)
    private String ruleCode;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private RiskLevel riskLevel;

    @Column(length = 256)
    private String title;

    @Column(length = 1000)
    private String detail;

    @Column(length = 64)
    private String requestId;

    @Column(length = 64)
    private String resourceCode;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private RiskEventStatus status = RiskEventStatus.OPEN;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
