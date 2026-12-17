package com.agentguard.domain.entity;

import com.agentguard.domain.enums.ApprovalStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 高危操作审批单。
 *
 * <p>流程：Agent 调用需要审批的资源 -> 网关返回 202 + 审批单号 -> 管理员在控制台批准
 * -> Agent 携带 {@code X-AgentGuard-Approval-Id} 重试 -> 网关校验通过后放行。
 *
 * <p>防滥用：同一 (Agent, 资源, 请求体哈希) 只保留一张待审批单，避免 Agent 反复刷单；
 * 批准后的单只能使用一次。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "approval_ticket", indexes = {
        @Index(name = "uk_approval_no", columnList = "ticketNo", unique = true),
        @Index(name = "idx_approval_status", columnList = "status"),
        @Index(name = "idx_approval_dedupe", columnList = "agentId,resourceCode,bodyHash,status")
})
public class ApprovalTicket extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String ticketNo;

    private Long agentId;

    @Column(length = 128)
    private String agentName;

    @Column(length = 64)
    private String resourceCode;

    /** 请求体哈希：审批通过后必须用"同一个请求体"重试，防止换参数绕过 */
    @Column(length = 64)
    private String bodyHash;

    @Column(length = 2000)
    private String requestSummary;

    @Column(length = 64)
    private String requestId;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private ApprovalStatus status = ApprovalStatus.PENDING;

    @Column(length = 64)
    private String approver;

    @Column(length = 512)
    private String comment;

    private Instant decidedAt;

    private Instant expiresAt;

    private Instant usedAt;
}
