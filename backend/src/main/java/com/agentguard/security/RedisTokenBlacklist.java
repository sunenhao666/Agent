package com.agentguard.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * 分布式令牌黑名单（Redis）。
 *
 * <p>多实例部署时必须外置：否则在节点 A 登出/吊销，节点 B 仍然认这个令牌。
 * key = jti，TTL = 令牌剩余有效期，到期自动清理，不需要额外定时任务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.security", name = "blacklist-mode", havingValue = "redis")
public class RedisTokenBlacklist implements TokenBlacklist {

    private static final String KEY_PREFIX = "agentguard:jwt:revoked:";

    private final StringRedisTemplate redisTemplate;

    @Override
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null) {
            return;
        }
        long ttlSeconds = expiresAt == null ? 3600 : Math.max(Duration.between(Instant.now(), expiresAt).getSeconds(), 1);
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + jti, "1", Duration.ofSeconds(ttlSeconds));
        } catch (Exception e) {
            log.error("写入 Redis 令牌黑名单失败，jti={}", jti, e);
        }
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + jti));
        } catch (Exception e) {
            log.error("查询 Redis 令牌黑名单失败，jti={}", jti, e);
            return false;
        }
    }
}
