package com.agentguard.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 本地令牌桶限流（默认实现）。
 *
 * <p>令牌桶 vs 固定窗口：令牌桶允许一定程度的突发（桶里有存量令牌），平均速率仍受控；
 * 固定窗口在窗口边界会出现"双倍流量"问题。代价是本地实现无法跨节点共享计数，
 * 集群部署需要用 Redis 版本。
 */
@Component
@ConditionalOnProperty(prefix = "agentguard.ratelimit", name = "mode", havingValue = "local", matchIfMissing = true)
public class LocalTokenBucketRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    @Override
    public RateLimitResult tryAcquire(String key, int qps) {
        if (qps <= 0) {
            return new RateLimitResult(false, 0, 0, 1000);
        }
        long now = System.nanoTime();
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(qps, now));
        synchronized (bucket) {
            double elapsedSeconds = (now - bucket.lastRefillNanos) / 1_000_000_000.0;
            bucket.capacity = qps;
            bucket.tokens = Math.min(qps, bucket.tokens + elapsedSeconds * qps);
            bucket.lastRefillNanos = now;
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return new RateLimitResult(true, qps, (int) Math.floor(bucket.tokens), 0);
            }
            long retryAfterMs = (long) Math.ceil((1 - bucket.tokens) / qps * 1000);
            return new RateLimitResult(false, qps, 0, Math.max(retryAfterMs, 1));
        }
    }

    private static class Bucket {
        private double tokens;
        private double capacity;
        private long lastRefillNanos;

        private Bucket(int capacity, long now) {
            this.tokens = capacity;
            this.capacity = capacity;
            this.lastRefillNanos = now;
        }
    }
}
