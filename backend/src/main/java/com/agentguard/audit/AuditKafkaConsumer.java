package com.agentguard.audit;

import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.AuditEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计消费者：批量拉取 -> 批量落库，失败的单条进死信队列（DLT）。
 *
 * <p>为什么 concurrency=1：哈希链要求同一条链严格按序写入，
 * 多线程消费会让 seq 与实际顺序错位。审计写入不是网关主链路，
 * 单线程 + 批量已经足够，真要更高吞吐可以按 chainId 拆分到不同消费者组。
 *
 * <p>死信处理：单条记录反序列化或落库失败时，不阻塞整批，
 * 把原始报文投到 {@code <topic>.dlt}，运维可以事后重放。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.audit", name = "mode", havingValue = "kafka")
public class AuditKafkaConsumer {

    private final AuditWriter auditWriter;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AgentGuardProperties properties;

    @KafkaListener(
            topics = "${agentguard.audit.topic}",
            groupId = "${agentguard.audit.group-id}",
            containerFactory = "auditKafkaListenerContainerFactory"
    )
    public void onBatch(List<String> payloads) {
        if (payloads == null || payloads.isEmpty()) {
            return;
        }
        List<AuditEvent> events = new ArrayList<>(payloads.size());
        for (String payload : payloads) {
            try {
                events.add(JsonUtils.fromJson(payload, AuditEvent.class));
            } catch (Exception e) {
                log.error("审计事件反序列化失败，转入死信队列", e);
                sendToDlt(payload);
            }
        }
        if (events.isEmpty()) {
            return;
        }
        // 必须按链分组写入：投递端用 agentId 决定 chainId（并把它作为 Kafka message key，
        // 保证同一条链的消息落在同一分区、顺序不乱），落库端就要按同样的规则分链，
        // 否则同一条链会出现多个写入者，seq / prevHash 直接分叉。
        Map<Integer, List<AuditEvent>> byChain = groupByChain(events, properties.getAudit().getChainPartitions());
        for (Map.Entry<Integer, List<AuditEvent>> entry : byChain.entrySet()) {
            writeChain(entry.getKey(), entry.getValue());
        }
    }

    /** 按链分组，组内保持到达顺序（链表实现，保证同链事件的先后关系不被重排） */
    static Map<Integer, List<AuditEvent>> groupByChain(List<AuditEvent> events, int partitions) {
        Map<Integer, List<AuditEvent>> byChain = new LinkedHashMap<>();
        for (AuditEvent event : events) {
            int chainId = AuditChainService.chainIdFor(event.agentId(), partitions);
            byChain.computeIfAbsent(chainId, k -> new ArrayList<>()).add(event);
        }
        return byChain;
    }

    private void writeChain(int chainId, List<AuditEvent> events) {
        try {
            auditWriter.writeBatch(events, chainId);
        } catch (Exception e) {
            // 整批失败（多半是数据库抖动）：逐条重试，仍然失败的进死信
            log.error("批量写审计失败，改为逐条重试，chainId={}, batchSize={}", chainId, events.size(), e);
            for (AuditEvent event : events) {
                try {
                    auditWriter.write(event, chainId);
                } catch (Exception ex) {
                    log.error("单条审计写入失败，转入死信队列，requestId={}", event.requestId(), ex);
                    sendToDlt(JsonUtils.toJson(event));
                }
            }
        }
    }

    private void sendToDlt(String payload) {
        try {
            kafkaTemplate.send(properties.getAudit().getTopic() + ".dlt", payload);
        } catch (Exception e) {
            log.error("写死信队列失败，事件内容：{}", payload, e);
        }
    }
}
