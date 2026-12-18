package com.agentguard.audit;

import com.agentguard.domain.dto.AuditEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审计分链路由测试。
 *
 * <p>背景：投递端（KafkaAuditSink）按 agentId 决定 chainId 并作为 Kafka message key，
 * 消费端必须用同一个公式分链落库。早先版本消费端把整批都写进 1 号链，
 * 会让"同一条链只有一个写入者"的前提失效——这类错配在链校验通过时看不出来，
 * 只有跨 Agent 排查因果关系时才会暴露，所以单独锁住。
 */
class AuditChainRoutingTest {

    @Test
    @DisplayName("chainId 由 agentId 对分链数取模得到，范围 1..partitions")
    void computesChainId() {
        assertThat(AuditChainService.chainIdFor(1L, 4)).isEqualTo(2);
        assertThat(AuditChainService.chainIdFor(4L, 4)).isEqualTo(1);
        assertThat(AuditChainService.chainIdFor(7L, 4)).isEqualTo(4);
        assertThat(AuditChainService.chainIdFor(1L, 1)).isEqualTo(1);
    }

    @Test
    @DisplayName("未认证（agentId 为空）统一落到 1 号链")
    void nullAgentGoesToFirstChain() {
        assertThat(AuditChainService.chainIdFor(null, 4)).isEqualTo(1);
    }

    @Test
    @DisplayName("分链数为 0 或负数时按 1 处理，不会抛异常")
    void toleratesInvalidPartitionCount() {
        assertThat(AuditChainService.chainIdFor(9L, 0)).isEqualTo(1);
        assertThat(AuditChainService.chainIdFor(9L, -3)).isEqualTo(1);
    }

    @Test
    @DisplayName("消费端按链分组，组内保持到达顺序")
    void groupsByChainPreservingOrder() {
        AuditEvent a1 = event("req-1", 1L);
        AuditEvent b1 = event("req-2", 2L);
        AuditEvent a2 = event("req-3", 1L);
        AuditEvent c1 = event("req-4", 3L);

        Map<Integer, List<AuditEvent>> grouped =
                AuditKafkaConsumer.groupByChain(List.of(a1, b1, a2, c1), 4);

        // agentId=1 -> 链 2；agentId=2 -> 链 3；agentId=3 -> 链 4
        assertThat(grouped).containsOnlyKeys(2, 3, 4);
        assertThat(grouped.get(2)).containsExactly(a1, a2);
        assertThat(grouped.get(3)).containsExactly(b1);
        assertThat(grouped.get(4)).containsExactly(c1);
    }

    private static AuditEvent event(String requestId, Long agentId) {
        return new AuditEvent(requestId, agentId, "agent-" + agentId, null, null,
                "weather.query", "invoke", "POST", "/gw/weather.query", "127.0.0.1",
                "ALLOW", null, null, null, "LOW", null, 200, 12L, 10, 20,
                "{}", "{}", "2026-12-18T00:00:00Z");
    }
}
