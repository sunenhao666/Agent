package com.agentguard.ratelimit;

/**
 * 限流结果。
 *
 * @param allowed       是否放行
 * @param limit         生效的 QPS 上限
 * @param remaining     剩余可用令牌
 * @param retryAfterMs  被限流时建议的等待毫秒数
 */
public record RateLimitResult(boolean allowed, int limit, int remaining, long retryAfterMs) {
}
