package com.agentguard.domain.entity;

import com.agentguard.domain.enums.AgentStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Agent（智能体）主体。每个 Agent 是一套独立的身份，可以拥有多把凭据、被多条策略约束。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "agent_info", indexes = {
        @Index(name = "uk_agent_code", columnList = "code", unique = true)
})
public class Agent extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 业务唯一标识，如 customer-service-bot */
    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(length = 512)
    private String description;

    @Column(length = 64)
    private String owner;

    /** 逗号分隔标签，策略可以用 AGENT_TAG 匹配 */
    @Column(length = 256)
    private String tags;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private AgentStatus status = AgentStatus.ACTIVE;

    /** 该 Agent 的默认 QPS 上限（策略条件未指定时使用） */
    private int maxQps = 100;
}
