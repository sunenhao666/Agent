package com.agentguard;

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

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * scope 越权必须计入熔断计数。
 *
 * <p>这是第四轮自查修掉的安全缺口：早期只有"策略层拒绝"会调用
 * {@code RiskService.onUnauthorizedAttempt}，而最典型的越权形态——凭据 scope 不覆盖资源——
 * 只返回 403、不计数，等于一个 Agent 可以无限次试探自己权限外的资源而不受惩罚。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=3",
                "agentguard.risk.auto-suspend-window-seconds=300",
                "agentguard.risk.high-frequency-per-minute=100000",
                // 必须用独立的内存库：多个 Spring 上下文默认共享同一个 H2（DB_CLOSE_DELAY=-1），
                // 而审计哈希链的链头是各上下文进程内缓存的 —— 两个上下文同时往同一条链写，
                // 会把链写分叉（这正是"同一条链只能有一个写入者"那条已知不足的真实体现）。
                "spring.datasource.url=jdbc:h2:mem:scopedenial;DB_CLOSE_DELAY=-1;MODE=MySQL"
        })
class ScopeDenialSuspensionTest {

    @Autowired
    private TestRestTemplate rest;

    @BeforeEach
    void setUpRestTemplate() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @DisplayName("连续 3 次 scope 越权 → Agent 自动熔断，后续连合法资源也被拒")
    void repeatedScopeDenialsSuspendAgent() {
        String code = "scope-probe-" + UUID.randomUUID().toString().substring(0, 8);
        Long agentId = createAgent(code);
        String[] credential = createCredential(agentId, "weather.query");
        String agentKey = credential[0] + ":" + credential[1];

        // 1) 越权调用：scope 里没有 order.create
        for (int i = 0; i < 3; i++) {
            ResponseEntity<String> denied = call("/gw/order.create", agentKey, "{\"sku\":\"A-1\"}");
            assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(denied.getHeaders().getFirst("X-AgentGuard-Blocked-By")).isEqualTo("AUTH");
        }

        // 2) 熔断后，连原本合法的 weather.query 也会被拒（Agent 状态不再是 ACTIVE）
        ResponseEntity<String> afterSuspend = call("/gw/weather.query", agentKey, "{\"city\":\"Beijing\"}");
        assertThat(afterSuspend.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(afterSuspend.getBody()).contains("SUSPENDED");

        // 3) 风险事件里应当有越权尝试与自动熔断两条
        JsonNode events = adminGet("/api/admin/risk-events?page=1&size=50&ruleCode=AGENT_AUTO_SUSPENDED")
                .path("data").path("items");
        assertThat(events).isNotEmpty();
    }

    private ResponseEntity<String> call(String path, String agentKey, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Agent-Key", agentKey);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
    }

    private String adminToken() {
        ResponseEntity<JsonNode> response = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", "admin", "password", "Admin@123"), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data").path("accessToken").asText();
    }

    private JsonNode adminGet(String path) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken());
        ResponseEntity<JsonNode> response = rest.exchange(path, HttpMethod.GET,
                new HttpEntity<>(headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private Long createAgent(String code) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("code", code, "name", "越权试探 Agent", "maxQps", 100);
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents", HttpMethod.POST,
                new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("data").path("id").asLong();
    }

    private String[] createCredential(Long agentId, String scopes) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken());
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, Object> body = Map.of("scopes", scopes, "description", "scope-denial-test");
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents/" + agentId + "/credentials",
                HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = response.getBody().path("data");
        return new String[]{data.path("keyId").asText(), data.path("secret").asText()};
    }
}
