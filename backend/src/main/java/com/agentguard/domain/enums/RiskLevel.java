package com.agentguard.domain.enums;

/**
 * 风险等级，同时用于资源和风险事件。
 */
public enum RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    public boolean atLeast(RiskLevel other) {
        return this.ordinal() >= other.ordinal();
    }
}
