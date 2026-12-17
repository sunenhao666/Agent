package com.agentguard.domain.entity;

import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 授权策略。一条策略 = 主体(谁) + 资源(什么) + 动作 + 条件 + 效果(允许/拒绝)。
 *
 * <p>判定规则：Deny 优先于 Allow；没有任何 Allow 命中时默认拒绝（fail-closed）。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "auth_policy", indexes = {
        @Index(name = "idx_policy_enabled", columnList = "enabled")
})
public class Policy extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(length = 512)
    private String description;

    /** 数值越大越先匹配（用于排序展示与命中列表顺序） */
    private int priority = 100;

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    private PolicyEffect effect;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private SubjectType subjectType = SubjectType.ANY;

    /** subjectType=AGENT 时填 agent code；=AGENT_TAG 时填标签 */
    @Column(length = 256)
    private String subjectValue;

    /** 支持逗号分隔多模式，支持 * 通配与前缀通配，如 crm.* */
    @Column(nullable = false, length = 256)
    private String resourcePattern;

    /** 逗号分隔动作，默认 invoke */
    @Column(length = 128)
    private String actions = "invoke";

    /** JSON 条件：时间窗、IP 网段、QPS 上限等，结构见 PolicyConditions */
    @Column(length = 1024)
    private String conditionsJson;

    private boolean enabled = true;

    @Version
    private Long version;
}
