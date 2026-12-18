package com.agentguard;

import com.agentguard.sdk.AgentGuardClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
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
 * 阶段3 集成测试：MCP Server（JSON-RPC）+ SDK。
 *
 * <p>重点验证"MCP 不是后门"：工具调用照样走网关鉴权与策略，
 * 越权调用会被拒绝并以 isError 返回给模型。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=100000",
                "agentguard.risk.high-frequency-per-minute=100000"
        })
class McpServerIntegrationTest {

    private static final String CS_KEY = "ak_demo_cs01:sk_demo_customer_service_2026";

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @BeforeEach
    void setUpRestTemplate() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @DisplayName("initialize：返回协议版本与服务信息")
    void initialize() {
        ResponseEntity<JsonNode> response = rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}", CS_KEY);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode result = response.getBody().path("result");
        assertThat(result.path("protocolVersion").asText()).isEqualTo("2024-11-05");
        assertThat(result.path("serverInfo").path("name").asText()).isEqualTo("agentguard-mcp");
    }

    @Test
    @DisplayName("tools/list：只暴露调用方 scope 内的工具，不泄露完整资源目录")
    void toolsList() {
        ResponseEntity<JsonNode> response = rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", CS_KEY);
        JsonNode tools = response.getBody().path("result").path("tools");
        assertThat(tools).isNotEmpty();
        List<String> names = tools.findValuesAsText("name");
        // 客服凭据 scope = weather.query, knowledge.search, crm.customer.read
        assertThat(names).contains("weather.query", "knowledge.search", "crm.customer.read");
        // 越权资源不应该出现在工具列表里（可见性收敛；真正的拦截仍在网关）
        assertThat(names).doesNotContain("order.cancel", "payment.refund", "file.delete");
        assertThat(tools.get(0).path("inputSchema").path("type").asText()).isEqualTo("object");

        // 资源上配了真实入参 schema：模型能按字段名传参，而不是只能猜一个 payload
        JsonNode weather = null;
        for (JsonNode tool : tools) {
            if ("weather.query".equals(tool.path("name").asText())) {
                weather = tool;
            }
        }
        assertThat(weather).isNotNull();
        assertThat(weather.path("inputSchema").path("properties").path("city").path("type").asText())
                .isEqualTo("string");
        assertThat(weather.path("inputSchema").path("required").toString()).contains("city");
    }

    @Test
    @DisplayName("tools/call：模型按 schema 字段名传参（不带 payload 包装）也能正确转发")
    void toolsCallWithSchemaStyleArguments() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather.query\",\"arguments\":{\"city\":\"Shenzhen\"}}}";
        ResponseEntity<JsonNode> response = rpc(body, CS_KEY);
        JsonNode result = response.getBody().path("result");
        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("content").get(0).path("text").asText()).contains("Shenzhen");
    }

    @Test
    @DisplayName("tools/list：不带凭据返回 JSON-RPC 错误 -32001，而不是全量工具目录")
    void toolsListWithoutCredential() {
        ResponseEntity<JsonNode> response = rpc("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\"}", null);
        assertThat(response.getBody().path("error").path("code").asInt()).isEqualTo(-32001);
        assertThat(response.getBody().has("result")).isFalse();
    }

    @Test
    @DisplayName("tools/call：正常调用经过网关成功转发")
    void toolsCallAllowed() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather.query\",\"arguments\":{\"payload\":{\"city\":\"Beijing\"}}}}";
        ResponseEntity<JsonNode> response = rpc(body, CS_KEY);
        JsonNode result = response.getBody().path("result");
        assertThat(result.path("isError").asBoolean()).isFalse();
        assertThat(result.path("content").get(0).path("text").asText()).contains("Beijing");
        assertThat(result.path("structuredContent").path("status").asInt()).isEqualTo(200);
    }

    @Test
    @DisplayName("tools/call：越权调用被网关拒绝，并以 isError 返回给模型")
    void toolsCallDenied() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"payment.refund\",\"arguments\":{\"payload\":{\"orderId\":\"ORD-1\",\"amount\":100}}}}";
        ResponseEntity<JsonNode> response = rpc(body, CS_KEY);
        JsonNode result = response.getBody().path("result");
        assertThat(result.path("isError").asBoolean()).isTrue();
        // 客服凭据的 scope 不含 payment.refund，认证层就会先拦下；
        // 如果换成 scope=* 的凭据，则会在策略层被 DENY 策略拒绝
        assertThat(result.path("structuredContent").path("blockedBy").asText()).isIn("AUTH", "POLICY");
        assertThat(result.path("structuredContent").path("status").asInt()).isEqualTo(403);
    }

    @Test
    @DisplayName("tools/call：不带凭据会被网关 401 拦下")
    void toolsCallWithoutCredential() {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"weather.query\",\"arguments\":{\"payload\":{\"city\":\"Beijing\"}}}}";
        ResponseEntity<JsonNode> response = rpc(body, null);
        JsonNode result = response.getBody().path("result");
        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(result.path("structuredContent").path("status").asInt()).isEqualTo(401);
    }

    @Test
    @DisplayName("未知方法返回 JSON-RPC 错误码 -32601")
    void unknownMethod() {
        ResponseEntity<JsonNode> response = rpc("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"resources/list\"}", CS_KEY);
        assertThat(response.getBody().path("error").path("code").asInt()).isEqualTo(-32601);
    }

    @Test
    @DisplayName("SDK：直接调网关 + 走 MCP 都能用")
    void sdkWorks() {
        AgentGuardClient client = new AgentGuardClient("http://127.0.0.1:" + port, CS_KEY);

        AgentGuardClient.InvokeResult result = client.invoke("weather.query", "{\"city\":\"Shanghai\"}");
        assertThat(result.allowed()).isTrue();
        assertThat(result.body()).contains("Shanghai");
        assertThat(result.decision()).isEqualTo("ALLOW");

        assertThat(client.listTools()).contains("weather.query");

        Map<String, Object> toolResult = client.callTool("knowledge.search",
                Map.of("payload", Map.of("query", "退款政策")));
        assertThat(toolResult.get("isError")).isEqualTo(false);
    }

    private ResponseEntity<JsonNode> rpc(String body, String agentKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (agentKey != null) {
            headers.set("X-Agent-Key", agentKey);
        }
        return rest.exchange("/mcp", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }
}
