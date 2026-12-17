package com.agentguard.domain.dto;

import com.agentguard.domain.entity.PolicyVersion;

import java.time.Instant;

public record PolicyVersionVO(
        Long id,
        Long policyId,
        Integer version,
        String changeType,
        String snapshotJson,
        String changedBy,
        String comment,
        Instant createdAt
) {
    public static PolicyVersionVO from(PolicyVersion v) {
        return new PolicyVersionVO(v.getId(), v.getPolicyId(), v.getVersion(), v.getChangeType(),
                v.getSnapshotJson(), v.getChangedBy(), v.getComment(), v.getCreatedAt());
    }
}
