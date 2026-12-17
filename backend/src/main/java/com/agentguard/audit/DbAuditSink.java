package com.agentguard.audit;

import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.AuditEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 直写模式：事件丢进独立线程池异步落库（默认，单机够用）。
 *
 * <p>线程池用的是 CallerRunsPolicy：队列满了就由网关线程自己写，
 * 宁可让网关慢一点，也不能把审计事件丢掉——这是"审计优先于性能"的取舍。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.audit", name = "mode", havingValue = "db", matchIfMissing = true)
public class DbAuditSink implements AuditSink {

    private final AuditWriter auditWriter;
    private final AgentGuardProperties properties;

    @Override
    @Async("auditExecutor")
    public void submit(AuditEvent event) {
        try {
            auditWriter.write(event, 1);
        } catch (Exception e) {
            log.error("写审计日志失败，requestId={}", event.requestId(), e);
        }
    }

    public int chainPartitions() {
        return properties.getAudit().getChainPartitions();
    }
}
