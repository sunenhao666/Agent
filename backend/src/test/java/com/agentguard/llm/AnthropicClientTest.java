package com.agentguard.llm;

import com.agentguard.common.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Anthropic Messages API 的请求组装与响应解析。
 *
 * <p>重点锁住它与 OpenAI 兼容协议的结构差异：system 提到顶层、tool_use / tool_result block、
 * max_tokens 必填、工具定义用 input_schema。
 */
class AnthropicClientTest {

    private static final LlmProviderConfig PROVIDER = new LlmProviderConfig(
            "anthropic", "anthropic", "https://api.anthropic.com", "sk-ant", "claude-3-5-sonnet-latest", 0.2, null);

    private static final List<LlmToolDef> TOOLS = List.of(new LlmToolDef(
            "weather_query", "查询天气", Map.of("type", "object")));

    @Test
    @DisplayName("请求体：system 提到顶层，工具调用/结果翻译成 content block")
    void buildsMessagesApiBody() {
        List<LlmMessage> messages = List.of(
                LlmMessage.system("你是助手"),
                LlmMessage.user("北京天气"),
                LlmMessage.assistant("我查一下", List.of(new LlmToolCall("toolu_1", "weather_query", "{\"city\":\"Beijing\"}"))),
                LlmMessage.toolResult("toolu_1", "{\"weather\":\"晴\"}"));

        JsonNode body = JsonUtils.mapper().valueToTree(
                AnthropicClient.buildRequestBody(PROVIDER, messages, TOOLS));

        // max_tokens 是必填项，没配也要给默认值
        assertThat(body.path("max_tokens").asInt()).isEqualTo(2048);
        assertThat(body.path("system").asText()).isEqualTo("你是助手");
        // system 不应该再出现在 messages 里
        assertThat(body.path("messages")).hasSize(3);
        assertThat(body.path("messages").get(0).path("role").asText()).isEqualTo("user");

        // assistant：text + tool_use 两个 block
        JsonNode assistant = body.path("messages").get(1);
        assertThat(assistant.path("role").asText()).isEqualTo("assistant");
        assertThat(assistant.path("content").get(0).path("type").asText()).isEqualTo("text");
        JsonNode toolUse = assistant.path("content").get(1);
        assertThat(toolUse.path("type").asText()).isEqualTo("tool_use");
        assertThat(toolUse.path("name").asText()).isEqualTo("weather_query");
        assertThat(toolUse.path("input").path("city").asText()).isEqualTo("Beijing");

        // 工具结果：必须是 user 消息里的 tool_result block
        JsonNode toolResult = body.path("messages").get(2);
        assertThat(toolResult.path("role").asText()).isEqualTo("user");
        assertThat(toolResult.path("content").get(0).path("type").asText()).isEqualTo("tool_result");
        assertThat(toolResult.path("content").get(0).path("tool_use_id").asText()).isEqualTo("toolu_1");

        // 工具定义字段名是 input_schema
        assertThat(body.path("tools").get(0).path("input_schema").path("type").asText()).isEqualTo("object");
        assertThat(body.path("tool_choice").path("type").asText()).isEqualTo("auto");
    }

    @Test
    @DisplayName("配置了 maxTokens 时用配置值")
    void usesConfiguredMaxTokens() {
        LlmProviderConfig provider = new LlmProviderConfig(
                "anthropic", "anthropic", "https://api.anthropic.com", "sk-ant", "claude", 0.2, 512);

        JsonNode body = JsonUtils.mapper().valueToTree(
                AnthropicClient.buildRequestBody(provider, List.of(LlmMessage.user("hi")), List.of()));

        assertThat(body.path("max_tokens").asInt()).isEqualTo(512);
    }

    @Test
    @DisplayName("解析：text + tool_use 混合的 content block")
    void parsesMixedBlocks() {
        ChatTurn turn = AnthropicClient.parseResponse("""
                {"content":[{"type":"text","text":"我先查天气"},
                {"type":"tool_use","id":"toolu_9","name":"weather_query","input":{"city":"Beijing"}}],
                "stop_reason":"tool_use"}
                """);

        assertThat(turn.content()).isEqualTo("我先查天气");
        assertThat(turn.wantsTools()).isTrue();
        assertThat(turn.toolCalls().get(0).id()).isEqualTo("toolu_9");
        assertThat(turn.toolCalls().get(0).name()).isEqualTo("weather_query");
        assertThat(turn.toolCalls().get(0).argumentsJson()).contains("Beijing");
    }

    @Test
    @DisplayName("解析：纯文本回答")
    void parsesTextOnly() {
        ChatTurn turn = AnthropicClient.parseResponse("""
                {"content":[{"type":"text","text":"今天晴，22 度"}],"stop_reason":"end_turn"}
                """);

        assertThat(turn.wantsTools()).isFalse();
        assertThat(turn.content()).isEqualTo("今天晴，22 度");
    }
}
