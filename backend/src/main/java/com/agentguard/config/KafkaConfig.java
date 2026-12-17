package com.agentguard.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;

/**
 * 审计消费者的容器工厂：开启批量监听 + 单线程消费。
 *
 * <p>批量监听（batch listener）让一次 poll 拿到多条记录、一次事务写库，
 * 相比逐条提交能把数据库往返次数降一个数量级；
 * 单线程是为了保证哈希链的写入顺序。
 */
@Configuration
@ConditionalOnProperty(prefix = "agentguard.audit", name = "mode", havingValue = "kafka")
public class KafkaConfig {

    @Bean("auditKafkaListenerContainerFactory")
    public ConcurrentKafkaListenerContainerFactory<String, String> auditKafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.setBatchListener(true);
        factory.setConcurrency(1);
        return factory;
    }
}
