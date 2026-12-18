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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 暴露面回归测试：调试面与诊断面不允许匿名访问。
 *
 * <p>背景：早期版本的 SecurityConfig 最后一条规则是 {@code anyRequest().permitAll()}，
 * 于是 /h2-console（H2 控制台能直接执行 SQL）、/v3/api-docs 与 /swagger-ui（暴露全部接口结构）、
 * /api/agent/providers（暴露平台接了哪些模型）全部匿名可访问。
 * 这类问题的特征是"没人主动开放，只是兜底规则把它漏出去了"，所以必须有用例钉住。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=100000",
                "agentguard.risk.high-frequency-per-minute=100000"
        })
class SecurityExposureTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("Swagger / OpenAPI 文档不允许匿名访问")
    void apiDocsRequireAdmin() {
        assertThat(anonymous("/v3/api-docs").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(anonymous("/swagger-ui/index.html").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("H2 控制台不允许匿名访问（它能直接执行 SQL）")
    void h2ConsoleRequiresAdmin() {
        assertThat(anonymous("/h2-console").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("模型供应商清单只给管理员")
    void providersRequireAdmin() {
        assertThat(anonymous("/api/agent/providers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("actuator 监控面：只放开 health 与 prometheus，其余要管理员")
    void actuatorIsNotPublic() {
        assertThat(anonymous("/actuator/metrics").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(anonymous("/actuator/health").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("/api 下未显式放行的路径默认拒绝（新增接口忘了加规则不会变成公开接口）")
    void unknownApiPathIsDeniedByDefault() {
        ResponseEntity<String> response = anonymous("/api/whatever-new-endpoint");
        assertThat(response.getStatusCode().value()).isIn(401, 403);
    }

    @Test
    @DisplayName("管理员登录后可以正常访问调试面")
    void adminCanAccessDebugSurface() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken());

        ResponseEntity<String> docs = rest.exchange("/v3/api-docs", HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        assertThat(docs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docs.getBody()).contains("AgentGuard");
    }

    private ResponseEntity<String> anonymous(String path) {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        return rest.getForEntity(path, String.class);
    }

    private String adminToken() {
        ResponseEntity<JsonNode> login = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", "admin", "password", "Admin@123"), JsonNode.class);
        return login.getBody().path("data").path("accessToken").asText();
    }
}
