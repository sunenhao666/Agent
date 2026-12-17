package com.agentguard.domain.dto;

import java.time.Instant;
import java.util.List;

/**
 * 创建 / 轮换凭据后的返回结果。secret 只在这一次返回，之后再也无法获取明文。
 */
public record CredentialCreatedVO(
        Long id,
        Long agentId,
        String keyId,
        String secret,
        String secretMasked,
        List<String> scopes,
        Instant expiresAt,
        Instant previousExpireAt,
        String tip
) {
}
