package com.agentguard.domain.dto;

import java.util.List;

public record LoginResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        AdminUserVO user
) {
    public record AdminUserVO(Long id, String username, String displayName, List<String> roles) {
    }
}
