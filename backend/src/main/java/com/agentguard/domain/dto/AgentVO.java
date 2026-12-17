package com.agentguard.domain.dto;

import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.enums.AgentStatus;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

public record AgentVO(
        Long id,
        String code,
        String name,
        String description,
        String owner,
        List<String> tags,
        AgentStatus status,
        int maxQps,
        long credentialCount,
        Instant createdAt,
        Instant updatedAt
) {
    public static AgentVO from(Agent a, long credentialCount) {
        return new AgentVO(a.getId(), a.getCode(), a.getName(), a.getDescription(), a.getOwner(),
                splitTags(a.getTags()), a.getStatus(), a.getMaxQps(), credentialCount,
                a.getCreatedAt(), a.getUpdatedAt());
    }

    public static List<String> splitTags(String tags) {
        if (tags == null || tags.isBlank()) {
            return List.of();
        }
        return Arrays.stream(tags.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
