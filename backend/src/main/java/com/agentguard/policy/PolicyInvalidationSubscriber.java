package com.agentguard.policy;

import com.agentguard.config.AgentGuardProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * 策略失效广播（订阅端）：收到消息后清空本节点的策略缓存。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.policy.broadcast", name = "enabled", havingValue = "true")
public class PolicyInvalidationSubscriber {

    private final AgentGuardProperties properties;
    private final PolicyCache policyCache;
    private final RedisConnectionFactory connectionFactory;

    private RedisMessageListenerContainer container;

    @PostConstruct
    public void start() throws Exception {
        container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        MessageListener listener = (message, pattern) -> {
            String payload = new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8);
            policyCache.invalidate();
            log.info("收到策略失效广播，已清空本地策略缓存: {}", payload);
        };
        container.addMessageListener(listener, new ChannelTopic(properties.getPolicy().getBroadcast().getChannel()));
        container.afterPropertiesSet();
        container.start();
        log.info("策略失效订阅已启动，channel={}", properties.getPolicy().getBroadcast().getChannel());
    }

    @PreDestroy
    public void stop() throws Exception {
        if (container != null) {
            container.destroy();
        }
    }
}
