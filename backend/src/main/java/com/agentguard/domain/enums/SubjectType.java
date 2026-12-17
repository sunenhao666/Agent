package com.agentguard.domain.enums;

/**
 * 策略主体类型：策略作用在谁身上。
 */
public enum SubjectType {
    /** 所有 Agent */
    ANY,
    /** 指定 Agent（填 agent code） */
    AGENT,
    /** 带某个标签的所有 Agent（填 tag） */
    AGENT_TAG
}
