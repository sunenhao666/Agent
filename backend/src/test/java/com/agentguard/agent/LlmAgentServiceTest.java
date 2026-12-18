package com.agentguard.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * LLM 工具名映射测试。
 *
 * <p>背景：OpenAI / DeepSeek 要求 function.name 匹配 {@code ^[a-zA-Z0-9_-]+$}，
 * 而网关资源编码形如 {@code weather.query}。这个映射错了会直接 400，
 * 是接入真实模型时才会暴露的问题，所以单独锁住。
 */
class LlmAgentServiceTest {

    @Test
    @DisplayName("资源编码中的点号等字符会被替换成下划线")
    void sanitizesResourceCode() {
        assertThat(LlmAgentService.toFunctionName("weather.query")).isEqualTo("weather_query");
        assertThat(LlmAgentService.toFunctionName("crm.customer.read")).isEqualTo("crm_customer_read");
        assertThat(LlmAgentService.toFunctionName("order.cancel")).isEqualTo("order_cancel");
    }

    @Test
    @DisplayName("映射后的函数名符合模型要求的正则")
    void matchesFunctionNamePattern() {
        assertThat(LlmAgentService.toFunctionName("payment.refund")).matches("^[a-zA-Z0-9_-]+$");
        assertThat(LlmAgentService.toFunctionName("demo.echo")).matches("^[a-zA-Z0-9_-]+$");
        assertThat(LlmAgentService.toFunctionName("a b/c:d")).matches("^[a-zA-Z0-9_-]+$");
    }

    @Test
    @DisplayName("空值与全非法字符有兜底")
    void handlesBlank() {
        assertThat(LlmAgentService.toFunctionName(null)).isEqualTo("tool");
        assertThat(LlmAgentService.toFunctionName("  ")).isEqualTo("tool");
        assertThat(LlmAgentService.toFunctionName("...")).isEqualTo("___");
    }

    @Test
    @DisplayName("不同资源编码规范化后重名时自动加序号，避免映射覆盖")
    void deduplicatesCollisions() {
        Map<String, String> taken = new LinkedHashMap<>();
        String first = LlmAgentService.uniqueFunctionName("weather.query", taken);
        taken.put(first, "weather.query");
        String second = LlmAgentService.uniqueFunctionName("weather_query", taken);
        taken.put(second, "weather_query");

        assertThat(first).isEqualTo("weather_query");
        assertThat(second).isEqualTo("weather_query_2");
        assertThat(taken).containsEntry(second, "weather_query");
    }
}
