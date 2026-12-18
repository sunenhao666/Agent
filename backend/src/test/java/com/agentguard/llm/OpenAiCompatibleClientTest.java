package com.agentguard.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.agentguard.common.JsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OpenAI 兼容协议的请求组装与响应解析（不联网，只锁协议细节）。
 *
 * <p>这些细节都是"接了真实供应商才暴露"的问题：函数名正则、content 不能为 null、
 * arguments 可能是字符串也可能是对象。
 */
class OpenAiCompatibleClientTest {

    private static final LlmProviderConfig PROVIDER = new LlmProviderConfig(
            "deepseek", "openai", "https://api.deepseek.com", "sk-test", "deepseek-chat", 0.2, null);

    private static final List<LlmToolDef> TOOLS = List.of(new LlmToolDef(
            "weather_query", "查询天气", Map.of("type", "object")));

    @Test
    @DisplayName("请求体：system/user/assistant(tool_calls)/tool 四类消息都符合协议")
    void buildsRequestBody() {
        List<LlmMessage> messages = List.of(
                LlmMessage.system("你是助手"),
                LlmMessage.user("北京天气"),
                LlmMessage.assistant(null, List.of(new LlmToolCall("call_1", "weather_query", "{\"city\":\"Beijing\"}"))),
                LlmMessage.toolResult("call_1", "{\"weather\":\"晴\"}"));

        JsonNode body = JsonUtils.mapper().valueToTree(
                OpenAiCompatibleClient.buildRequestBody(PROVIDER, messages, TOOLS));

        assertThat(body.path("model").asText()).isEqualTo("deepseek-chat");
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(body.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(body.path("tools").get(0).path("function").path("name").asText()).isEqualTo("weather_query");

        JsonNode msgs = body.path("messages");
        assertThat(msgs).hasSize(4);
        // assistant 的 content 不能是 null（部分供应商会报错）
        assertThat(msgs.get(2).path("content").asText()).isEmpty();
        assertThat(msgs.get(2).path("tool_calls").get(0).path("function").path("name").asText())
                .isEqualTo("weather_query");
        assertThat(msgs.get(2).path("tool_calls").get(0).path("function").path("arguments").asText())
                .isEqualTo("{\"city\":\"Beijing\"}");
        // 工具结果必须带 tool_call_id
        assertThat(msgs.get(3).path("role").asText()).isEqualTo("tool");
        assertThat(msgs.get(3).path("tool_call_id").asText()).isEqualTo("call_1");
    }

    @Test
    @DisplayName("没有工具时不发 tools / tool_choice（部分供应商对空数组敏感）")
    void omitsToolsWhenEmpty() {
        JsonNode body = JsonUtils.mapper().valueToTree(
                OpenAiCompatibleClient.buildRequestBody(PROVIDER, List.of(LlmMessage.user("hi")), List.of()));

        assertThat(body.has("tools")).isFalse();
        assertThat(body.has("tool_choice")).isFalse();
    }

    @Test
    @DisplayName("解析：纯文本回答")
    void parsesTextAnswer() {
        ChatTurn turn = OpenAiCompatibleClient.parseResponse("""
                {"choices":[{"message":{"role":"assistant","content":"今天晴，22 度"}}]}
                """);

        assertThat(turn.wantsTools()).isFalse();
        assertThat(turn.content()).isEqualTo("今天晴，22 度");
    }

    @Test
    @DisplayName("解析：工具调用（arguments 为字符串）")
    void parsesToolCalls() {
        ChatTurn turn = OpenAiCompatibleClient.parseResponse("""
                {"choices":[{"message":{"role":"assistant","content":null,
                "tool_calls":[{"id":"call_abc","type":"function",
                "function":{"name":"weather_query","arguments":"{\\"city\\":\\"Beijing\\"}"}}]}}]}
                """);

        assertThat(turn.wantsTools()).isTrue();
        assertThat(turn.content()).isEmpty();
        assertThat(turn.toolCalls().get(0).id()).isEqualTo("call_abc");
        assertThat(turn.toolCalls().get(0).name()).isEqualTo("weather_query");
        assertThat(turn.toolCalls().get(0).argumentsJson()).contains("Beijing");
    }

    @Test
    @DisplayName("解析：arguments 是对象时也能兼容")
    void parsesObjectArguments() {
        ChatTurn turn = OpenAiCompatibleClient.parseResponse("""
                {"choices":[{"message":{"content":"","tool_calls":[{"id":"c1",
                "function":{"name":"weather_query","arguments":{"city":"Shanghai"}}}]}}]}
                """);

        assertThat(turn.toolCalls().get(0).argumentsJson()).contains("Shanghai");
    }

    @Test
    @DisplayName("解析：供应商返回 error 结构时明确报错")
    void surfacesProviderError() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        OpenAiCompatibleClient.parseResponse("{\"error\":{\"message\":\"invalid api key\"}}"))
                .isInstanceOf(com.agentguard.common.BizException.class)
                .hasMessageContaining("模型返回错误");
    }
}
