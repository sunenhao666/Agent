package com.agentguard.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 分布式滑动窗口限流（Redis ZSET + Lua）。
 *
 * <p>为什么不用固定窗口：固定窗口在窗口边界会出现"双倍流量"——前一秒末尾和后一秒开头各打满一次限额。
 * 滑动窗口记录每次请求的时间戳，任意 1 秒内都不超过限额，边界没有漏洞。
 *
 * <p>为什么用 Lua：ZREMRANGEBYSCORE + ZCARD + ZADD 三步必须原子执行，
 * 否则并发下会出现"计数已满但仍放行"或"加了记录却没设过期"。
 *
 * <p>代价：ZSET 存的是请求时间戳，内存占用与 QPS 成正比；
 * 超高 QPS 场景应改用计数分桶（滑动窗口计数器）或 Redis Cell 的令牌桶。
 */
@Component
@ConditionalOnProperty(prefix = "agentguard.ratelimit", name = "mode", havingValue = "redis")
public class RedisSlidingWindowRateLimiter implements RateLimiter {

    private static final String SCRIPT = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local window = tonumber(ARGV[2])
            local limit = tonumber(ARGV[3])
            local member = ARGV[4]

            redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
            local count = redis.call('ZCARD', key)
            if count < limit then
              redis.call('ZADD', key, now, member)
              redis.call('PEXPIRE', key, window)
              return {1, limit - count - 1, 0}
            else
              local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
              local retry = 0
              if oldest[2] ~= nil then
                retry = tonumber(oldest[2]) + window - now
              end
              return {0, 0, retry}
            end
            """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> redisScript;

    public RedisSlidingWindowRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.redisScript = new DefaultRedisScript<>(SCRIPT, List.class);
    }

    @Override
    public RateLimitResult tryAcquire(String key, int qps) {
        if (qps <= 0) {
            return new RateLimitResult(false, 0, 0, 1000);
        }
        long now = System.currentTimeMillis();
        String redisKey = "agentguard:rl:" + key;
        String member = now + "-" + java.util.UUID.randomUUID();

        @SuppressWarnings("unchecked")
        List<Long> result = (List<Long>) redisTemplate.execute(redisScript,
                List.of(redisKey), String.valueOf(now), "1000", String.valueOf(qps), member);

        if (result == null || result.isEmpty()) {
            // Redis 异常时放行，避免限流组件故障拖垮业务（可用性优先，可按需改成 fail-closed）
            return new RateLimitResult(true, qps, qps, 0);
        }
        boolean allowed = result.get(0) != null && result.get(0) == 1L;
        int remaining = result.get(1) == null ? 0 : result.get(1).intValue();
        long retryAfter = result.get(2) == null ? 0 : Math.max(result.get(2), 1);
        return new RateLimitResult(allowed, qps, remaining, retryAfter);
    }
}
