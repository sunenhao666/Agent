package com.agentguard.llm;

import com.agentguard.common.BizException;
import com.agentguard.common.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容协议适配器。
 *
 * <p>覆盖绝大多数供应商：OpenAI、DeepSeek、通义千问（DashScope 兼容模式）、Kimi（Moonshot）、
 * 智谱 GLM、火山方舟（豆包）、SiliconFlow、OpenRouter、本地 Ollama……它们的共同点是
 * 都实现了 {@code POST {baseUrl}/chat/completions} + function calling。
 *
 * <p>差异点（各家踩过的坑）在这里统一处理：
 * <ul>
 *     <li>函数名必须匹配 {@code ^[a-zA-Z0-9_-]+$} —— 由 {@code LlmAgentService} 做映射；</li>
 *     <li>{@code content} 给 null 时部分供应商会报错，统一给空串；</li>
 *     <li>{@code arguments} 有的返回字符串、有的返回对象，两种都兼容。</li>
 * </ul>
 */
@Slf4j
@Component
public class OpenAiCompatibleClient implements LlmProtocolClient {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public String protocol() {
        return LlmProviderConfig.PROTOCOL_OPENAI;
    }

    @Override
    public ChatTurn chat(LlmProviderConfig provider, List<LlmMessage> messages, List<LlmToolDef> tools) {
        String url = trimSlash(provider.baseUrl()) + "/chat/completions";
        String body = JsonUtils.toJson(buildRequestBody(provider, messages, tools));
        try {
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofSeconds(60));
            String raw = RestClient.builder().requestFactory(factory).build()
                    .post()
                    .uri(url)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + provider.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return parseResponse(raw);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            // 不回显 API Key，只给可排查的摘要
            log.error("调用模型失败: provider={}, model={}, error={}", provider.name(), provider.model(), e.getMessage());
            throw BizException.badRequest("调用模型失败（provider=" + provider.name() + "）: "
                    + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + truncate(e.getMessage(), 300)));
        }
    }

    /** 组装请求体（静态方法，便于单测锁住协议细节） */
    public static Map<String, Object> buildRequestBody(LlmProviderConfig provider,
                                                       List<LlmMessage> messages,
                                                       List<LlmToolDef> tools) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", provider.model());
        body.put("messages", messages.stream().map(LlmMessage::toOpenAi).toList());
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools.stream().map(LlmToolDef::toOpenAi).toList());
            body.put("tool_choice", "auto");
        }
        body.put("temperature", provider.temperature());
        if (provider.maxTokens() != null && provider.maxTokens() > 0) {
            body.put("max_tokens", provider.maxTokens());
        }
        return body;
    }

    /** 解析响应体：只取第一候选的文本与工具调用 */
    public static ChatTurn parseResponse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw BizException.badRequest("模型返回空响应");
        }
        JsonNode root;
        try {
            root = JsonUtils.mapper().readTree(raw);
        } catch (Exception e) {
            throw BizException.badRequest("模型响应不是合法 JSON: " + truncate(raw, 200));
        }
        if (root.hasNonNull("error")) {
            throw BizException.badRequest("模型返回错误: " + truncate(root.path("error").toString(), 300));
        }
        JsonNode message = root.path("choices").path(0).path("message");
        if (message.isMissingNode()) {
            throw BizException.badRequest("模型响应缺少 choices[0].message: " + truncate(raw, 200));
        }
        String content = message.path("content").isNull() ? "" : message.path("content").asText("");
        List<LlmToolCall> calls = new ArrayList<>();
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray()) {
            for (JsonNode call : toolCalls) {
                String id = call.path("id").asText("call_" + calls.size());
                JsonNode function = call.path("function");
                String name = function.path("name").asText("");
                JsonNode arguments = function.path("arguments");
                // 多数返回字符串，个别返回对象
                String argumentsJson = arguments.isTextual() ? arguments.asText() : arguments.toString();
                if (name.isBlank()) {
                    continue;
                }
                calls.add(new LlmToolCall(id, name, argumentsJson));
            }
        }
        return new ChatTurn(content, calls);
    }

    private static String trimSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }
}
