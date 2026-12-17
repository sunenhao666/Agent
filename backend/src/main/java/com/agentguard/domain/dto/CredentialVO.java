package com.agentguard.domain.dto;

import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.domain.enums.CredentialType;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

public record CredentialVO(
        Long id,
        Long agentId,
        CredentialType type,
        String keyId,
        String secretMasked,
        List<String> scopes,
        CredentialStatus status,
        Instant expiresAt,
        Instant previousExpireAt,
        Instant lastUsedAt,
        String description,
        Instant createdAt
) {
    public static CredentialVO from(Credential c) {
        return new CredentialVO(c.getId(), c.getAgentId(), c.getType(), c.getKeyId(), c.getSecretMasked(),
                splitScopes(c.getScopes()), c.getStatus(), c.getExpiresAt(), c.getPreviousExpireAt(),
                c.getLastUsedAt(), c.getDescription(), c.getCreatedAt());
    }

    public static List<String> splitScopes(String scopes) {
        if (scopes == null || scopes.isBlank()) {
            return List.of();
        }
        return Arrays.stream(scopes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
