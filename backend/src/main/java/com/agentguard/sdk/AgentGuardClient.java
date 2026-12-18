package com.agentguard.sdk;

import com.agentguard.common.JsonUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AgentGuard Java SDK：给 Agent 开发者用的最小客户端。
 *
 * <p>只依赖 JDK 自带的 HttpClient，没有任何第三方依赖，可以直接拷进任何 Java 项目。
 *
 * <p>两种用法：
 * <ul>
 *     <li>{@link #invoke} —— 直接调网关：{@code POST /gw/{resourceCode}}</li>
 *     <li>{@link #callTool} / {@link #listTools} —— 走 MCP 协议，适合给 LLM 当工具集</li>
 * </ul>
 *
 * <p>典型代码：
 * <pre>{@code
 * AgentGuardClient client = new AgentGuardClient("http://localhost:8080",
 *         "ak_demo_cs01:sk_demo_customer_service_2026");
 *
 * InvokeResult result = client.invoke("weather.query", "{\"city\":\"Beijing\"}");
 * if (result.approvalId() != null) {
 *     // 需要人工审批：把单号交给用户去审批，批准后带单号重试
 *     result = client.invoke("order.cancel", body, result.approvalId());
 * }
 * System.out.println(result.status() + " " + result.body());
 * }</pre>
 */
public class AgentGuardClient {

    private final String baseUrl;
    private final String agentKey;
    private final HttpClient http;
    private final Duration timeout;

    public AgentGuardClient(String baseUrl, String agentKey) {
        this(baseUrl, agentKey, Duration.ofSeconds(15));
    }

    public AgentGuardClient(String baseUrl, String agentKey, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.agentKey = agentKey;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** 网关调用结果：除了响应体，把判定过程也带回来，方便 Agent 自诊断 */
    public record InvokeResult(int status, String body, String decision, String blockedBy,
                               String approvalId, String requestId) {
        public boolean allowed() {
            return status >= 200 && status < 300;
        }

        public boolean needsApproval() {
            return status == 202 && approvalId != null;
        }
    }

    public InvokeResult invoke(String resourceCode, String jsonBody) {
        return invoke(resourceCode, jsonBody, null);
    }

    /**
     * 调用受保护资源。
     *
     * @param approvalId 审批单号；高危资源首次调用会返回 202 + 单号，批准后带上单号重试
     */
    public InvokeResult invoke(String resourceCode, String jsonBody, String approvalId) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (approvalId != null) {
            headers.put("X-AgentGuard-Approval-Id", approvalId);
        }
        HttpResponse<String> response = post("/gw/" + resourceCode, jsonBody == null ? "{}" : jsonBody, headers);
        return new InvokeResult(
                response.statusCode(),
                response.body(),
                header(response, "X-AgentGuard-Decision"),
                header(response, "X-AgentGuard-Blocked-By"),
                header(response, "X-AgentGuard-Approval-Id"),
                header(response, "X-Request-Id"));
    }

    /** MCP：列出可用工具 */
    @SuppressWarnings("unchecked")
    public List<String> listTools() {
        Map<String, Object> result = rpc("tools/list", Map.of());
        List<String> names = new ArrayList<>();
        Object tools = result.get("tools");
        if (tools instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> tool) {
                    names.add(String.valueOf(((Map<String, Object>) tool).get("name")));
                }
            }
        }
        return names;
    }

    /** MCP：调用工具，arguments 形如 {"payload": {...}} */
    public Map<String, Object> callTool(String name, Map<String, Object> arguments) {
        return rpc("tools/call", Map.of("name", name, "arguments", arguments == null ? Map.of() : arguments));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> rpc(String method, Map<String, Object> params) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", System.currentTimeMillis());
        request.put("method", method);
        request.put("params", params);

        HttpResponse<String> response = post("/mcp", JsonUtils.toJson(request), Map.of());
        Map<String, Object> body = JsonUtils.fromJson(response.body(), LinkedHashMap.class);
        if (body.containsKey("error")) {
            throw new IllegalStateException("MCP 调用失败: " + JsonUtils.toJson(body.get("error")));
        }
        Object result = body.get("result");
        return result instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private HttpResponse<String> post(String path, String jsonBody, Map<String, String> extraHeaders) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("X-Agent-Key", agentKey)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody));
        extraHeaders.forEach(builder::header);
        try {
            return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException("调用 AgentGuard 失败: " + path + " - " + e.getMessage(), e);
        }
    }

    private static String header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElse(null);
    }
}
