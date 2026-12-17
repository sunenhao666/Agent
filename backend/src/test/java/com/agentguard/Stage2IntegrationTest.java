package com.agentguard;

import com.agentguard.audit.AuditChainService;
import com.agentguard.domain.entity.AuditLog;
import com.agentguard.repository.AuditLogRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 阶段2 集成测试：人工审批、审计哈希链防篡改、策略版本与回滚、策略冲突检测。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=100000",
                "agentguard.risk.high-frequency-per-minute=100000"
        })
class Stage2IntegrationTest {

    private static final String OPS_KEY = "ak_demo_ops01:sk_demo_ops_automation_2026";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditChainService auditChainService;

    @BeforeEach
    void setUpRestTemplate() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    // ------------------------------------------------------------------ 审批流

    @Test
    @DisplayName("高危操作：先返回 202 + 审批单号，批准后凭单号放行，且审批单只能用一次")
    void approvalFlow() {
        String body = "{\"orderId\":\"ORD-TEST-001\",\"reason\":\"用户申请取消\"}";

        // 1) 首次调用：需要审批
        ResponseEntity<String> pending = callGateway("/gw/order.cancel", OPS_KEY, body, null);
        assertThat(pending.getStatusCode().value()).isEqualTo(202);
        String ticketNo = pending.getHeaders().getFirst("X-AgentGuard-Approval-Id");
        assertThat(ticketNo).isNotBlank();
        assertThat(pending.getHeaders().getFirst("X-AgentGuard-Blocked-By")).isEqualTo("APPROVAL");

        // 2) 未批准就带单号重试：仍然拒绝
        ResponseEntity<String> retryBeforeApprove = callGateway("/gw/order.cancel", OPS_KEY, body, ticketNo);
        assertThat(retryBeforeApprove.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 3) 管理员批准
        HttpHeaders admin = adminHeaders();
        ResponseEntity<JsonNode> approved = rest.exchange("/api/admin/approvals/" + ticketNo + "/approve",
                HttpMethod.POST, new HttpEntity<>(Map.of("comment", "确认是用户本人申请"), admin), JsonNode.class);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody().path("data").path("status").asText()).isEqualTo("APPROVED");

        // 4) 凭单号重试：放行
        ResponseEntity<String> allowed = callGateway("/gw/order.cancel", OPS_KEY, body, ticketNo);
        assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(allowed.getBody()).contains("CANCELLED");

        // 5) 同一张单再用来调第二次：拒绝（防止一单多用）
        ResponseEntity<String> reuse = callGateway("/gw/order.cancel", OPS_KEY, body, ticketNo);
        assertThat(reuse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("审批单与请求体绑定：换了参数就不能复用审批结果")
    void approvalIsBoundToRequestBody() {
        String body = "{\"orderId\":\"ORD-BIND-001\",\"reason\":\"用户申请取消\"}";
        ResponseEntity<String> pending = callGateway("/gw/order.cancel", OPS_KEY, body, null);
        String ticketNo = pending.getHeaders().getFirst("X-AgentGuard-Approval-Id");

        rest.exchange("/api/admin/approvals/" + ticketNo + "/approve", HttpMethod.POST,
                new HttpEntity<>(Map.of("comment", "ok"), adminHeaders()), JsonNode.class);

        ResponseEntity<String> tampered = callGateway("/gw/order.cancel", OPS_KEY,
                "{\"orderId\":\"ORD-OTHER-999\",\"reason\":\"换成别的订单\"}", ticketNo);
        assertThat(tampered.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(tampered.getBody()).contains("请求体不一致");
    }

    // ------------------------------------------------------------------ 哈希链

    @Test
    @DisplayName("审计哈希链：正常写入可校验通过，篡改任意一条都会被定位出来")
    void auditChainDetectsTampering() throws InterruptedException {
        for (int i = 0; i < 3; i++) {
            callGateway("/gw/weather.query", "ak_demo_cs01:sk_demo_customer_service_2026",
                    "{\"city\":\"Beijing\"}", null);
        }
        // 审计是异步写的，等它落库
        waitForAuditRows(3);

        AuditChainService.ChainVerifyResult before = auditChainService.verify(1);
        assertThat(before.valid()).isTrue();
        assertThat(before.total()).isGreaterThan(0);

        // 模拟"有人直接改数据库"
        List<AuditLog> chain = auditLogRepository.findByChainIdOrderBySeqAsc(1);
        AuditLog victim = chain.get(chain.size() - 2);
        victim.setRespSummary("{\"result\":\"hacked\"}");
        auditLogRepository.save(victim);

        AuditChainService.ChainVerifyResult after = auditChainService.verify(1);
        assertThat(after.valid()).isFalse();
        assertThat(after.brokenSeq()).isEqualTo(victim.getSeq());
        assertThat(after.message()).contains("篡改");

        // 还原，避免影响其它用例
        auditChainService.reload();
    }

    // ------------------------------------------------------------------ 策略版本

    @Test
    @DisplayName("策略版本：每次修改留快照，可以回滚到历史版本")
    void policyVersionAndRollback() {
        HttpHeaders admin = adminHeaders();
        Map<String, Object> create = Map.of(
                "name", "版本测试策略",
                "description", "用于验证版本与回滚",
                "priority", 300,
                "effect", "ALLOW",
                "subjectType", "AGENT",
                "subjectValue", "data-analysis-agent",
                "resourcePattern", "weather.query",
                "actions", "invoke",
                "enabled", true);
        ResponseEntity<JsonNode> created = rest.exchange("/api/admin/policies", HttpMethod.POST,
                new HttpEntity<>(create, admin), JsonNode.class);
        Long policyId = created.getBody().path("data").path("id").asLong();

        Map<String, Object> update = Map.of(
                "name", "版本测试策略（改错了）",
                "description", "用于验证版本与回滚",
                "priority", 300,
                "effect", "DENY",
                "subjectType", "AGENT",
                "subjectValue", "data-analysis-agent",
                "resourcePattern", "weather.query",
                "actions", "invoke",
                "enabled", true);
        rest.exchange("/api/admin/policies/" + policyId, HttpMethod.PUT,
                new HttpEntity<>(update, admin), JsonNode.class);

        ResponseEntity<JsonNode> versions = rest.exchange("/api/admin/policies/" + policyId + "/versions",
                HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class);
        JsonNode items = versions.getBody().path("data");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("version").asInt()).isEqualTo(2);
        assertThat(items.get(0).path("changeType").asText()).isEqualTo("UPDATE");

        ResponseEntity<JsonNode> rolledBack = rest.exchange(
                "/api/admin/policies/" + policyId + "/rollback/1", HttpMethod.POST,
                new HttpEntity<>(admin), JsonNode.class);
        assertThat(rolledBack.getBody().path("data").path("name").asText()).isEqualTo("版本测试策略");
        assertThat(rolledBack.getBody().path("data").path("effect").asText()).isEqualTo("ALLOW");

        // 回滚本身也会留一条版本记录
        ResponseEntity<JsonNode> versionsAfter = rest.exchange("/api/admin/policies/" + policyId + "/versions",
                HttpMethod.GET, new HttpEntity<>(admin), JsonNode.class);
        assertThat(versionsAfter.getBody().path("data").size()).isEqualTo(3);
        assertThat(versionsAfter.getBody().path("data").get(0).path("changeType").asText()).isEqualTo("ROLLBACK");

        rest.exchange("/api/admin/policies/" + policyId, HttpMethod.DELETE,
                new HttpEntity<>(admin), JsonNode.class);
    }

    @Test
    @DisplayName("策略冲突检测：新增与现有 DENY 相反的 ALLOW 会被提示")
    void conflictDetectionWarnsOnOppositeEffect() {
        Map<String, Object> request = Map.of(
                "name", "允许客服退款（危险）",
                "priority", 400,
                "effect", "ALLOW",
                "subjectType", "ANY",
                "resourcePattern", "payment.refund",
                "actions", "invoke",
                "enabled", true);
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/policies/conflicts", HttpMethod.POST,
                new HttpEntity<>(request, adminHeaders()), JsonNode.class);
        JsonNode warnings = response.getBody().path("data");
        assertThat(warnings).isNotEmpty();
        assertThat(warnings.get(0).asText()).contains("冲突");
        assertThat(warnings.get(0).asText()).contains("DENY");
    }

    // ------------------------------------------------------------------ 辅助

    private void waitForAuditRows(int expected) throws InterruptedException {
        long baseline = auditLogRepository.count();
        for (int i = 0; i < 50; i++) {
            if (auditLogRepository.count() >= baseline + expected) {
                return;
            }
            Thread.sleep(200);
        }
        // 兜底再等一小会儿，避免异步线程池排队
        Thread.sleep(1000);
    }

    private ResponseEntity<String> callGateway(String path, String agentKey, String body, String approvalTicket) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Agent-Key", agentKey);
        // 运维 Agent 的策略带内网网段条件，测试里伪造一个内网来源
        headers.set("X-Forwarded-For", "10.1.2.3");
        if (approvalTicket != null) {
            headers.set("X-AgentGuard-Approval-Id", approvalTicket);
        }
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private HttpHeaders adminHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(adminToken());
        return headers;
    }

    private String adminToken() {
        ResponseEntity<JsonNode> response = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", "admin", "password", "Admin@123"), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data").path("accessToken").asText();
    }
}
