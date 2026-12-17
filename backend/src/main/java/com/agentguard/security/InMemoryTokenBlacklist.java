package com.agentguard.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版令牌黑名单：key = jti，value = 过期时间，定时清理已过期的条目。
 * 只适用于单实例；多实例请把 agentguard.security.blacklist-mode 设为 redis。
 */
@Component
@ConditionalOnProperty(prefix = "agentguard.security", name = "blacklist-mode", havingValue = "local", matchIfMissing = true)
public class InMemoryTokenBlacklist implements TokenBlacklist {

    private final Map<String, Instant> revoked = new ConcurrentHashMap<>();

    @Override
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null) {
            return;
        }
        revoked.put(jti, expiresAt == null ? Instant.now().plusSeconds(3600) : expiresAt);
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null) {
            return false;
        }
        Instant exp = revoked.get(jti);
        if (exp == null) {
            return false;
        }
        if (exp.isBefore(Instant.now())) {
            revoked.remove(jti);
            return false;
        }
        return true;
    }

    @Scheduled(fixedDelay = 60_000)
    public void cleanUp() {
        Instant now = Instant.now();
        revoked.entrySet().removeIf(e -> e.getValue().isBefore(now));
    }
}
