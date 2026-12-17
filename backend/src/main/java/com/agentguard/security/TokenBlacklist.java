package com.agentguard.security;

import java.time.Instant;

/**
 * 令牌吊销表。短期令牌无法"改数据库"，只能维护黑名单；
 * 单机用内存实现即可，集群部署换成 Redis（key=jti，TTL=令牌剩余有效期）。
 */
public interface TokenBlacklist {

    void revoke(String jti, Instant expiresAt);

    boolean isRevoked(String jti);
}
