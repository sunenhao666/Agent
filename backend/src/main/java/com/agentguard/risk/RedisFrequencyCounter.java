package com.agentguard.risk;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 分布式频率计数器（Redis INCR + EXPIRE，Lua 保证原子）。
 *
 * <p>窗口语义：key 在第一次计数时设置 TTL，TTL 到期后 key 自动消失、计数归零。
 * 这是"固定窗口"，实现简单、O(1)；对风控阈值来说精度足够。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.risk", name = "counter-mode", havingValue = "redis")
public class RedisFrequencyCounter implements FrequencyCounter {

    private static final String KEY_PREFIX = "agentguard:risk:";
    private static final String SCRIPT = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
              redis.call('EXPIRE', KEYS[1], tonumber(ARGV[1]))
            end
            return current
            """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>(SCRIPT, Long.class);

    @Override
    public long increment(String key, long windowSeconds) {
        try {
            Long current = redisTemplate.execute(script, List.of(KEY_PREFIX + key), String.valueOf(windowSeconds));
            return current == null ? 1 : current;
        } catch (Exception e) {
            // Redis 故障时返回 1（不触发风控），避免风控组件拖垮主链路
            log.error("Redis 频率计数失败，key={}", key, e);
            return 1;
        }
    }

    @Override
    public void reset(String key) {
        try {
            redisTemplate.delete(KEY_PREFIX + key);
        } catch (Exception e) {
            log.error("重置 Redis 频率计数失败，key={}", key, e);
        }
    }
}
