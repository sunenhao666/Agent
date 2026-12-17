package com.agentguard.ratelimit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 分布式限流（Redis 固定窗口 + Lua 脚本保证原子性）。
 *
 * <p>需要启动 Redis 并设置 agentguard.ratelimit.mode=redis。
 * Lua 脚本把"计数 + 过期"放在一次原子执行里，避免并发下 INCR 与 EXPIRE 之间丢过期时间。
 *
 * <p>生产环境还可以进一步优化：固定窗口有边界双倍流量问题，
 * 可以换成滑动窗口（ZSET）或带预热的令牌桶（Redis Cell 模块）。
 */
@Component
@ConditionalOnProperty(prefix = "agentguard.ratelimit", name = "mode", havingValue = "redis")
public class RedisRateLimiter implements RateLimiter {

    private static final String SCRIPT = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('EXPIRE', KEYS[1], 1)
            end
            return current
            """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> redisScript;

    public RedisRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.redisScript = new DefaultRedisScript<>(SCRIPT, Long.class);
    }

    @Override
    public RateLimitResult tryAcquire(String key, int qps) {
        if (qps <= 0) {
            return new RateLimitResult(false, 0, 0, 1000);
        }
        String redisKey = "agentguard:rl:" + key;
        Long current = redisTemplate.execute(redisScript, List.of(redisKey));
        long count = current == null ? 1 : current;
        if (count <= qps) {
            return new RateLimitResult(true, qps, (int) (qps - count), 0);
        }
        return new RateLimitResult(false, qps, 0, 1000);
    }
}
