package com.agentguard.domain.dto;

import java.time.Instant;
import java.util.List;

/**
 * 令牌自省结果（RFC 7662 风格）。
 */
public record IntrospectResponse(
        boolean active,
        String tokenType,
        String jti,
        Long agentId,
        String agentCode,
        String keyId,
        List<String> scopes,
        Instant issuedAt,
        Instant expiresAt
) {
    public static IntrospectResponse inactive() {
        return new IntrospectResponse(false, null, null, null, null, null, null, null, null);
    }
}
