package com.agentguard.llm;

import com.agentguard.common.BizException;
import com.agentguard.common.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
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
 * Anthropic Messages API 适配器。
 *
 * <p>为什么单独一个适配器：Claude 的协议与 OpenAI 兼容协议<b>结构上不同</b>——
 * <ul>
 *     <li>系统提示是顶层 {@code system} 字段，不是一条 message；</li>
 *     <li>工具定义用 {@code input_schema}（不是 {@code parameters}），且 {@code max_tokens} 必填；</li>
 *     <li>工具调用/结果用 content block：{@code tool_use} / {@code tool_result}，而不是独立 message。</li>
 * </ul>
 * 认证头也不同（{@code x-api-key} + {@code anthropic-version}）。
 *
 * <p>把它放在这里，是为了证明"多供应商抽象"不是只对 OpenAI 兼容协议成立——
 * 真遇到协议差异时，抽象层该怎么切。
 */
@Slf4j
@Component
public class AnthropicClient implements LlmProtocolClient {

    private static final String API_VERSION = "2023-06-01";
    private static final int DEFAULT_MAX_TOKENS = 2048;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public String protocol() {
        return LlmProviderConfig.PROTOCOL_ANTHROPIC;
    }

    @Override
    public ChatTurn chat(LlmProviderConfig provider, List<LlmMessage> messages, List<LlmToolDef> tools) {
        String base = trimSlash(provider.baseUrl());
        String url = base.endsWith("/v1") ? base + "/messages" : base + "/v1/messages";
        String body = JsonUtils.toJson(buildRequestBody(provider, messages, tools));
        try {
            JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
            factory.setReadTimeout(Duration.ofSeconds(60));
            String raw = RestClient.builder().requestFactory(factory).build()
                    .post()
                    .uri(url)
                    .header("x-api-key", provider.apiKey())
                    .header("anthropic-version", API_VERSION)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return parseResponse(raw);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("调用模型失败: provider={}, model={}, error={}", provider.name(), provider.model(), e.getMessage());
            throw BizException.badRequest("调用模型失败（provider=" + provider.name() + "）: "
                    + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " - " + truncate(e.getMessage(), 300)));
        }
    }

    /** 组装请求体：system 提到顶层，工具调用/结果翻译成 content block */
    public static Map<String, Object> buildRequestBody(LlmProviderConfig provider,
                                                       List<LlmMessage> messages,
                                                       List<LlmToolDef> tools) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", provider.model());
        body.put("max_tokens", provider.maxTokens() == null || provider.maxTokens() <= 0
                ? DEFAULT_MAX_TOKENS : provider.maxTokens());
        body.put("temperature", provider.temperature());

        StringBuilder system = new StringBuilder();
        List<Map<String, Object>> converted = new ArrayList<>();
        for (LlmMessage message : messages) {
            switch (message.role()) {
                case "system" -> {
                    if (!system.isEmpty()) {
                        system.append("\n\n");
                    }
                    system.append(message.content() == null ? "" : message.content());
                }
                case "user" -> converted.add(Map.of("role", "user",
                        "content", List.of(Map.of("type", "text", "text", nullToEmpty(message.content())))));
                case "assistant" -> {
                    List<Map<String, Object>> blocks = new ArrayList<>();
                    if (message.content() != null && !message.content().isBlank()) {
                        blocks.add(Map.of("type", "text", "text", message.content()));
                    }
                    for (LlmToolCall call : message.toolCalls()) {
                        Map<String, Object> block = new LinkedHashMap<>();
                        block.put("type", "tool_use");
                        block.put("id", call.id());
                        block.put("name", call.name());
                        block.put("input", parseObject(call.argumentsJson()));
                        blocks.add(block);
                    }
                    if (!blocks.isEmpty()) {
                        converted.add(Map.of("role", "assistant", "content", blocks));
                    }
                }
                case "tool" -> {
                    Map<String, Object> block = new LinkedHashMap<>();
                    block.put("type", "tool_result");
                    block.put("tool_use_id", message.toolCallId());
                    block.put("content", nullToEmpty(message.content()));
                    converted.add(Map.of("role", "user", "content", List.of(block)));
                }
                default -> log.warn("忽略未知角色的消息: {}", message.role());
            }
        }
        if (!system.isEmpty()) {
            body.put("system", system.toString());
        }
        body.put("messages", converted);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools.stream().map(LlmToolDef::toAnthropic).toList());
            body.put("tool_choice", Map.of("type", "auto"));
        }
        return body;
    }

    /** 解析响应：把 text / tool_use 两类 block 归一化 */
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
        StringBuilder text = new StringBuilder();
        List<LlmToolCall> calls = new ArrayList<>();
        for (JsonNode block : root.path("content")) {
            String type = block.path("type").asText("");
            if ("text".equals(type)) {
                text.append(block.path("text").asText(""));
            } else if ("tool_use".equals(type)) {
                calls.add(new LlmToolCall(block.path("id").asText("call_" + calls.size()),
                        block.path("name").asText(""),
                        block.path("input").toString()));
            }
        }
        return new ChatTurn(text.toString(), calls);
    }

    private static Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = JsonUtils.fromJson(json, LinkedHashMap.class);
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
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
