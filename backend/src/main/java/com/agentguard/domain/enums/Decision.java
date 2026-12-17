package com.agentguard.domain.enums;

/**
 * 策略判定结果（只表达"策略层面是否允许"，限流/风控拦截另用 blockedBy 字段记录）。
 */
public enum Decision {
    ALLOW,
    DENY
}
