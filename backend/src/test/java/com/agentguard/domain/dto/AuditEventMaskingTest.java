package com.agentguard.domain.dto;

import com.agentguard.domain.enums.Decision;
import com.agentguard.gateway.AgentContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审计摘要脱敏：审计是长期留存的数据，摘要里不能出现原始 PII。
 */
class AuditEventMaskingTest {

    @Test
    @DisplayName("请求/响应摘要中的手机号、身份证、银行卡、邮箱在入库前被打码")
    void summariesAreMasked() {
        AgentContext ctx = new AgentContext();
        ctx.setRequestId("req-1");
        ctx.setMethod("POST");
        ctx.setPath("/gw/crm.customer.read");
        ctx.setResourceCode("crm.customer.read");
        ctx.setBody("{\"phone\":\"13812345678\",\"idCard\":\"110101199003071234\","
                + "\"card\":\"6222021234567890123\",\"email\":\"alice@example.com\"}");
        ctx.setResponseBody("{\"mobile\":\"13987654321\"}");
        ctx.setDecision(Decision.ALLOW);
        ctx.setResponseStatus(200);

        AuditEvent event = AuditEvent.from(ctx, 1000);

        assertThat(event.reqSummary()).doesNotContain("13812345678", "110101199003071234",
                "6222021234567890123", "alice@example.com");
        assertThat(event.reqSummary()).contains("138****5678", "110101********1234", "a***@example.com");
        assertThat(event.respSummary()).doesNotContain("13987654321").contains("139****4321");
    }

    @Test
    @DisplayName("摘要仍然保留结构与长度上限，不影响排障")
    void summaryKeepsStructureAndTruncation() {
        AgentContext ctx = new AgentContext();
        ctx.setRequestId("req-2");
        ctx.setBody("{\"city\":\"Beijing\"}");
        ctx.setResponseBody("x".repeat(500));
        ctx.setDecision(Decision.ALLOW);

        AuditEvent event = AuditEvent.from(ctx, 100);

        assertThat(event.reqSummary()).isEqualTo("{\"city\":\"Beijing\"}");
        // 截断后追加 "...(truncated)"
        assertThat(event.respSummary()).hasSizeLessThanOrEqualTo(100 + 14);
    }
}
