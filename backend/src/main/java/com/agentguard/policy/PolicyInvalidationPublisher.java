package com.agentguard.policy;

import com.agentguard.config.AgentGuardProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 策略失效广播（发布端）。
 *
 * <p>单实例时策略缓存写后本地失效即可；多实例部署时，节点 A 改了策略，
 * 节点 B 的进程内缓存不会自动失效——要么等 TTL，要么靠广播。
 * 这里用 Redis pub/sub：写操作后发布一条消息，所有节点收到后清空本地缓存。
 *
 * <p>pub/sub 的取舍：消息不持久化，节点短暂掉线会漏消息。
 * 对策略缓存来说影响有限（最多是缓存没及时刷新），需要强一致可换配置中心（Nacos/Apollo）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PolicyInvalidationPublisher {

    private final AgentGuardProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    public void publish(String reason) {
        if (!properties.getPolicy().getBroadcast().isEnabled()) {
            return;
        }
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return;
        }
        try {
            String payload = reason + "|" + System.currentTimeMillis();
            redisTemplate.convertAndSend(properties.getPolicy().getBroadcast().getChannel(), payload);
            log.info("已广播策略失效: {}", payload);
        } catch (Exception e) {
            log.error("广播策略失效失败（本地缓存已失效，其他节点可能延迟生效）", e);
        }
    }
}
