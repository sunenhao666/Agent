package com.agentguard;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实 Agent 主循环的端到端测试：LLM → MCP 工具调用 → 网关 → 上游 → 回喂模型 → 最终回答。
 *
 * <p>为什么用"本地假模型"而不是真的调 DeepSeek/OpenAI：
 * <ul>
 *     <li>CI 里没有密钥，也不该依赖外网；</li>
 *     <li>真正要验证的是<b>我们的</b>链路（供应商解析、协议组装、工具名映射、工具结果回喂），
 *         而不是对方模型的推理质量；</li>
 *     <li>假模型的行为是确定的：第一轮一定要求调 {@code weather.query}，第二轮看到工具结果后给文本答案。</li>
 * </ul>
 * 这也是"多供应商"改造带来的直接好处：主循环可以被确定性地测试。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=100000",
                "agentguard.risk.high-frequency-per-minute=100000",
                "spring.datasource.url=jdbc:h2:mem:llmloop;DB_CLOSE_DELAY=-1;MODE=MySQL"
        })
class LlmAgentLoopTest {

    private static final String CS_KEY = "ak_demo_cs01:sk_demo_customer_service_2026";

    private static HttpServer server;
    private static int mockPort;
    /** 记录假模型收到的每次请求，便于断言"工具结果确实回喂了" */
    private static final List<String> RECEIVED = new CopyOnWriteArrayList<>();

    static {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mockPort = server.getAddress().getPort();
            server.createContext("/chat/completions", exchange -> {
                String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                RECEIVED.add(requestBody);
                boolean hasToolResult = requestBody.contains("\"role\":\"tool\"");
                String response = hasToolResult
                        ? """
                        {"choices":[{"message":{"role":"assistant","content":"北京今天晴，22 度。"}}]}
                        """
                        : """
                        {"choices":[{"message":{"role":"assistant","content":null,
                        "tool_calls":[{"id":"call_1","type":"function",
                        "function":{"name":"weather_query","arguments":"{\\"payload\\":{\\"city\\":\\"Beijing\\"}}"}}]}}]}
                        """;
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            server.start();
        } catch (IOException e) {
            throw new IllegalStateException("启动假模型失败", e);
        }
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerMockProvider(DynamicPropertyRegistry registry) {
        registry.add("agentguard.llm.enabled", () -> "true");
        registry.add("agentguard.llm.default-provider", () -> "mock");
        registry.add("agentguard.llm.providers.mock.base-url", () -> "http://127.0.0.1:" + mockPort);
        registry.add("agentguard.llm.providers.mock.api-key", () -> "sk-mock");
        registry.add("agentguard.llm.providers.mock.model", () -> "mock-model");
    }

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("完整闭环：模型要求调工具 → 网关放行 → 工具结果回喂 → 模型给最终答案")
    void agentLoopWithMockProvider() {
        RECEIVED.clear();
        ResponseEntity<JsonNode> response = runAgent("{\"task\":\"北京天气怎么样？\"}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode data = response.getBody().path("data");
        assertThat(data.path("answer").asText()).contains("22 度");
        assertThat(data.path("provider").asText()).isEqualTo("mock");
        assertThat(data.path("model").asText()).isEqualTo("mock-model");
        assertThat(data.path("rounds").asInt()).isEqualTo(2);

        // 工具调用确实经过网关并成功（状态码 200），且模型看到的是合规函数名
        JsonNode step = data.path("steps").get(0);
        assertThat(step.path("name").asText()).isEqualTo("weather.query");
        assertThat(step.path("status").asInt()).isEqualTo(200);
        assertThat(step.path("result").asText()).contains("Beijing");

        // 第一轮请求里带了工具定义；第二轮请求里带了工具结果
        assertThat(RECEIVED).hasSize(2);
        assertThat(RECEIVED.get(0)).contains("weather_query").contains("\"tools\"");
        assertThat(RECEIVED.get(1)).contains("\"role\":\"tool\"").contains("call_1");
    }

    @Test
    @DisplayName("供应商列表可查询（仅管理员），且不会泄露密钥")
    void providersEndpointListsConfiguredProviders() {
        ResponseEntity<JsonNode> response = rest.exchange("/api/agent/providers", HttpMethod.GET,
                new HttpEntity<>(adminHeaders()), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode providers = response.getBody().path("data");
        assertThat(providers).isNotEmpty();
        JsonNode mock = null;
        for (JsonNode provider : providers) {
            if ("mock".equals(provider.path("name").asText())) {
                mock = provider;
            }
        }
        assertThat(mock).isNotNull();
        assertThat(mock.path("configured").asBoolean()).isTrue();
        assertThat(mock.path("isDefault").asBoolean()).isTrue();
        // 响应里绝不能出现密钥
        assertThat(response.getBody().toString()).doesNotContain("sk-mock");
    }

    @Test
    @DisplayName("供应商列表不对匿名开放：它会暴露平台接了哪些模型")
    void providersEndpointRequiresAdmin() {
        ResponseEntity<JsonNode> response = rest.getForEntity("/api/agent/providers", JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private HttpHeaders adminHeaders() {
        ResponseEntity<JsonNode> login = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", "admin", "password", "Admin@123"), JsonNode.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(login.getBody().path("data").path("accessToken").asText());
        return headers;
    }

    @Test
    @DisplayName("指定未知供应商：明确报错，而不是回退到默认供应商")
    void unknownProviderIsRejected() {
        ResponseEntity<JsonNode> response = runAgent("{\"task\":\"你好\",\"provider\":\"not-exist\"}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().path("message").asText()).contains("未知的模型供应商");
    }

    @Test
    @DisplayName("按请求覆盖模型名")
    void modelCanBeOverridden() {
        RECEIVED.clear();
        ResponseEntity<JsonNode> response = runAgent("{\"task\":\"北京天气怎么样？\",\"model\":\"mock-model-v2\"}");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("data").path("model").asText()).isEqualTo("mock-model-v2");
        assertThat(RECEIVED.get(0)).contains("mock-model-v2");
    }

    private ResponseEntity<JsonNode> runAgent(String body) {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Agent-Key", CS_KEY);
        return rest.exchange("/api/agent/run", HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class);
    }
}
