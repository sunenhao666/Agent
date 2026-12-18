package com.agentguard.agent;

import com.agentguard.common.BizException;
import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.mcp.McpServerService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 真实 LLM Agent：用 DeepSeek 的 function calling 驱动工具调用，
 * 每次工具调用都经由 MCP → 网关，因此同样受鉴权、策略、限流、风控、审计约束。
 *
 * <p>这个类存在的意义不是"接个模型"，而是演示一条完整的安全闭环：
 * <pre>
 *   用户任务 -> LLM 决策 -> MCP 工具调用 -> 网关（鉴权/策略/风控）-> 上游
 *                                   ↑ 拒绝时把原因回喂给模型
 * </pre>
 * 当模型被间接提示词注入诱导去调用越权资源时，网关会拒绝，
 * 模型只能如实告诉用户"该操作被平台拒绝"，而不会真的拿到数据。
 *
 * <p>API Key 只从环境变量 DEEPSEEK_API_KEY 读取，不写入代码与仓库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmAgentService {

    private final AgentGuardProperties properties;
    private final McpServerService mcpServerService;

    public record Step(String type, String name, String arguments, String result, Integer status) {
    }

    public record AgentRunResult(String answer, List<Step> steps, int rounds, String model) {
    }

    private RestClient client() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder()
                .baseUrl(properties.getLlm().getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public AgentRunResult run(String task, Map<String, String> callerHeaders, String clientIp) {
        if (!properties.getLlm().isEnabled() || properties.getLlm().getApiKey() == null
                || properties.getLlm().getApiKey().isBlank()) {
            throw BizException.badRequest("未启用 LLM Agent：请设置环境变量 DEEPSEEK_API_KEY 并把 agentguard.llm.enabled 设为 true");
        }

        List<Step> steps = new ArrayList<>();
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content",
                "你是企业内部的 AI 助手，可以通过工具完成任务。"
                        + "工具调用由 AgentGuard 网关执行，可能被拒绝；被拒绝时请如实说明原因，不要重试同样的越权操作，也不要编造结果。"));
        messages.add(Map.of("role", "user", "content", task));

        // 只把调用方"看得到"的工具交给模型（MCP 会按凭据 scope 过滤），
        // 既避免模型反复试探越权工具，也避免平台资源目录被完整暴露。
        ToolBinding binding = toOpenAiTools(mcpServerService.listTools(callerHeaders));
        List<Map<String, Object>> tools = binding.tools();
        Map<String, String> functionNameToCode = binding.functionNameToCode();
        int maxRounds = Math.max(properties.getLlm().getMaxRounds(), 1);
        String answer = "";

        for (int round = 1; round <= maxRounds; round++) {
            JsonNode response = chat(messages, tools);
            JsonNode message = response.path("choices").path(0).path("message");
            JsonNode toolCalls = message.path("tool_calls");

            if (!toolCalls.isArray() || toolCalls.isEmpty()) {
                answer = message.path("content").asText("");
                return new AgentRunResult(answer, steps, round, properties.getLlm().getModel());
            }

            // 把模型这一轮的决定原样放进对话历史
            messages.add(JsonUtils.mapper().convertValue(message, LinkedHashMap.class));

            for (JsonNode toolCall : toolCalls) {
                String id = toolCall.path("id").asText();
                String functionName = toolCall.path("function").path("name").asText();
                String arguments = toolCall.path("function").path("arguments").asText("{}");
                // 模型看到的是合规的函数名（不含点号），调用网关时要换回真实资源编码
                String resourceCode = functionNameToCode.getOrDefault(functionName, functionName);

                Map<String, Object> params = new LinkedHashMap<>();
                params.put("name", resourceCode);
                params.put("arguments", parseArguments(arguments));

                Map<String, Object> result = mcpServerService.callTool(params, callerHeaders, clientIp);
                String text = extractText(result);
                Integer status = extractStatus(result);
                steps.add(new Step("tool_call", resourceCode, arguments, text, status));

                messages.add(Map.of("role", "tool", "tool_call_id", id, "content", text));
            }
        }
        return new AgentRunResult("已达到最大工具调用轮数（" + maxRounds + "），任务未完成。", steps, maxRounds,
                properties.getLlm().getModel());
    }

    private JsonNode chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getLlm().getModel());
        body.put("messages", messages);
        body.put("tools", tools);
        body.put("tool_choice", "auto");
        body.put("temperature", 0.2);

        try {
            String raw = client().post()
                    .uri("/chat/completions")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getLlm().getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JsonUtils.toJson(body))
                    .retrieve()
                    .body(String.class);
            return JsonUtils.mapper().readTree(raw);
        } catch (Exception e) {
            // 不回显 API Key，只给出可排查的摘要
            log.error("调用 LLM 失败: {}", e.getMessage());
            throw BizException.badRequest("调用 LLM 失败: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + e.getMessage()));
        }
    }

    private static Map<String, Object> parseArguments(String arguments) {
        try {
            return JsonUtils.fromJson(arguments == null || arguments.isBlank() ? "{}" : arguments, LinkedHashMap.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static String extractText(Map<String, Object> result) {
        Object content = result.get("content");
        if (content instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            Object text = ((Map<String, Object>) first).get("text");
            return text == null ? "" : String.valueOf(text);
        }
        return JsonUtils.toJson(result);
    }

    @SuppressWarnings("unchecked")
    private static Integer extractStatus(Map<String, Object> result) {
        Object structured = result.get("structuredContent");
        if (structured instanceof Map<?, ?> map) {
            Object status = ((Map<String, Object>) map).get("status");
            return status instanceof Number n ? n.intValue() : null;
        }
        return null;
    }

    /**
     * MCP 工具定义 -> OpenAI function calling 工具定义。
     *
     * <p>OpenAI / DeepSeek 要求 function.name 匹配 {@code ^[a-zA-Z0-9_-]+$}，
     * 而我们的资源编码形如 {@code weather.query}，必须做一次名称映射，
     * 调用网关时再换回真实编码（否则模型会被网关当成未知资源）。
     */
    private static ToolBinding toOpenAiTools(List<Map<String, Object>> mcpTools) {
        List<Map<String, Object>> tools = new ArrayList<>();
        Map<String, String> functionNameToCode = new LinkedHashMap<>();
        for (Map<String, Object> tool : mcpTools) {
            String code = String.valueOf(tool.get("name"));
            String functionName = uniqueFunctionName(code, functionNameToCode);

            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", functionName);
            function.put("description", tool.get("description"));
            function.put("parameters", tool.get("inputSchema"));
            tools.add(Map.of("type", "function", "function", function));
            functionNameToCode.put(functionName, code);
        }
        return new ToolBinding(tools, functionNameToCode);
    }

    /** 资源编码 -> 合规函数名；重名时追加序号，避免映射覆盖 */
    static String uniqueFunctionName(String code, Map<String, String> taken) {
        String base = toFunctionName(code);
        String candidate = base;
        int suffix = 2;
        while (taken.containsKey(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    /** 把任意资源编码规范化成模型可接受的函数名 */
    static String toFunctionName(String code) {
        if (code == null || code.isBlank()) {
            return "tool";
        }
        String sanitized = code.replaceAll("[^a-zA-Z0-9_-]", "_");
        return sanitized.isBlank() ? "tool" : sanitized;
    }

    private record ToolBinding(List<Map<String, Object>> tools, Map<String, String> functionNameToCode) {
    }
}
