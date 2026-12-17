package com.agentguard.domain.dto;

import java.util.List;

public record TokenResponse(
        String access_token,
        String token_type,
        long expires_in,
        String scope,
        String jti,
        List<String> scopes
) {
}
