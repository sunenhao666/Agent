package com.agentguard.audit;

import com.agentguard.domain.dto.AuditEvent;

/**
 * 审计落地通道抽象。
 *
 * <p>网关主链路只负责"产出事件"，至于事件是异步直写数据库、还是投递到 Kafka，
 * 由配置 {@code agentguard.audit.mode} 决定。这样主链路代码不感知基础设施，
 * 也方便讲清"从单机线程池演进到消息队列"的改造路径。
 */
public interface AuditSink {

    void submit(AuditEvent event);
}
