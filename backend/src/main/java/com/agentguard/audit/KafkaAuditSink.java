package com.agentguard.audit;

import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.AuditEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Kafka 模式：网关只负责把事件投递出去，落库由消费者批量完成。
 *
 * <p>为什么值得多这一跳：
 * <ul>
 *     <li>削峰：突发流量下审计写入不会拖慢网关主链路；</li>
 *     <li>解耦：后续要做归档到对象存储、实时风控分析，只需加消费者，不动网关；</li>
 *     <li>可靠：Kafka 本身有副本与重试，比"线程池 + 数据库"更能扛住抖动。</li>
 * </ul>
 *
 * <p>降级策略：发送失败（Broker 不可用、序列化异常）时退回直写数据库，
 * 保证"审计不丢"；代价是这段时间主链路会承担写库开销。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.audit", name = "mode", havingValue = "kafka")
public class KafkaAuditSink implements AuditSink {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AuditWriter auditWriter;
    private final AgentGuardProperties properties;

    @Override
    public void submit(AuditEvent event) {
        String topic = properties.getAudit().getTopic();
        int chainId = chainIdOf(event);
        String payload;
        try {
            payload = JsonUtils.toJson(event);
        } catch (Exception e) {
            log.error("审计事件序列化失败，改为直写数据库，requestId={}", event.requestId(), e);
            fallback(event, chainId);
            return;
        }
        try {
            kafkaTemplate.send(topic, String.valueOf(chainId), payload)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.error("审计事件投递 Kafka 失败，改为直写数据库，requestId={}", event.requestId(), ex);
                            fallback(event, chainId);
                        }
                    });
        } catch (Exception e) {
            log.error("审计事件投递 Kafka 异常，改为直写数据库，requestId={}", event.requestId(), e);
            fallback(event, chainId);
        }
    }

    /** 按 Agent 分链：同一个 Agent 的调用落在同一条链上，顺序与因果关系可追溯 */
    private int chainIdOf(AuditEvent event) {
        int partitions = Math.max(properties.getAudit().getChainPartitions(), 1);
        if (event.agentId() == null) {
            return 1;
        }
        return (int) (Math.abs(event.agentId()) % partitions) + 1;
    }

    private void fallback(AuditEvent event, int chainId) {
        try {
            auditWriter.write(event, chainId);
        } catch (Exception e) {
            log.error("审计降级直写仍然失败，requestId={}", event.requestId(), e);
        }
    }
}
