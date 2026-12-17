package com.agentguard.domain.enums;

/**
 * Agent 生命周期状态。SUSPENDED 会被网关直接拒绝（熔断）。
 */
public enum AgentStatus {
    ACTIVE,
    SUSPENDED,
    DISABLED
}
