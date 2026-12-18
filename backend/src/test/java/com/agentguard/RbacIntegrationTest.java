package com.agentguard;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 管理台 RBAC 测试。
 *
 * <p>背景：早期版本把角色写进了令牌和 SecurityContext，但没有任何授权规则消费它，
 * 结果"审计员只读"只是文档里的说法——auditor 实际上能改策略、吊销凭据。
 * 这类"看起来有权限模型、其实没生效"的缺口是面试里最容易被追问穿的，
 * 所以用测试把"只读"钉死。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RbacIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("审计员可以读审计日志")
    void auditorCanRead() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/audit-logs?page=1&size=10",
                HttpMethod.GET, new HttpEntity<>(headers("auditor", "Audit@123")), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @DisplayName("审计员不能创建 Agent（写操作要求 ADMIN）")
    void auditorCannotWrite() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents", HttpMethod.POST,
                new HttpEntity<>(Map.of("code", "rbac-test-agent", "name", "RBAC 测试", "maxQps", 10),
                        headers("auditor", "Audit@123")),
                JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @DisplayName("审计员不能删除策略")
    void auditorCannotDeletePolicy() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/policies/1", HttpMethod.DELETE,
                new HttpEntity<>(headers("auditor", "Audit@123")), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @DisplayName("管理员可以执行写操作")
    void adminCanWrite() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents", HttpMethod.POST,
                new HttpEntity<>(Map.of("code", "rbac-admin-agent", "name", "RBAC 管理员测试", "maxQps", 10),
                        headers("admin", "Admin@123")),
                JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @DisplayName("不带令牌访问管理台接口返回 401")
    void anonymousIsUnauthorized() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents", HttpMethod.GET,
                new HttpEntity<>(new HttpHeaders()), JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(401);
    }

    private HttpHeaders headers(String username, String password) {
        ResponseEntity<JsonNode> login = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", username, "password", password), JsonNode.class);
        assertThat(login.getStatusCode().value()).isEqualTo(200);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(login.getBody().path("data").path("accessToken").asText());
        return headers;
    }
}
