package com.agentguard.ratelimit;

/**
 * 限流器抽象。默认本地令牌桶；集群下切换为 Redis 实现（配置 agentguard.ratelimit.mode=redis）。
 */
public interface RateLimiter {

    /**
     * @param key 限流维度，如 agentId:resourceCode
     * @param qps 允许的每秒请求数
     */
    RateLimitResult tryAcquire(String key, int qps);
}
