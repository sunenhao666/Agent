package com.agentguard.domain.dto;

import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;

import java.time.Instant;

public record PolicyVO(
        Long id,
        String name,
        String description,
        int priority,
        PolicyEffect effect,
        SubjectType subjectType,
        String subjectValue,
        String resourcePattern,
        String actions,
        String conditionsJson,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt
) {
    public static PolicyVO from(Policy p) {
        return new PolicyVO(p.getId(), p.getName(), p.getDescription(), p.getPriority(), p.getEffect(),
                p.getSubjectType(), p.getSubjectValue(), p.getResourcePattern(), p.getActions(),
                p.getConditionsJson(), p.isEnabled(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
