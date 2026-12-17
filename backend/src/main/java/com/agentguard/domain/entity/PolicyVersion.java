package com.agentguard.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 策略版本快照：每次新增/修改/启停/删除/回滚都留一份，支持"改错了能退回去"。
 *
 * <p>为什么需要：权限策略一旦改错，要么导致越权（少写 DENY），要么导致业务全挂（多写 DENY）。
 * 没有版本历史就只能靠人肉回滚，而且说不清"上周三到底是谁改的"。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "policy_version", indexes = {
        @Index(name = "idx_policy_version", columnList = "policyId,version")
})
public class PolicyVersion extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long policyId;

    /** 该策略的第几个版本，从 1 递增 */
    private Integer version;

    /** CREATE / UPDATE / ENABLE / DISABLE / DELETE / ROLLBACK */
    @Column(length = 32)
    private String changeType;

    /** 当时的完整策略内容（PolicySaveRequest 的 JSON），回滚时直接反序列化 */
    @Column(columnDefinition = "TEXT")
    private String snapshotJson;

    @Column(length = 64)
    private String changedBy;

    @Column(length = 512)
    private String comment;
}
