package com.agentguard.domain.enums;

/**
 * 高危操作审批单状态。
 */
public enum ApprovalStatus {
    /** 待审批 */
    PENDING,
    /** 已批准，Agent 可凭单号重试一次 */
    APPROVED,
    /** 已拒绝 */
    REJECTED,
    /** 已使用（批准后只能消费一次，避免一单多用） */
    USED,
    /** 超时未处理 */
    EXPIRED
}
