package com.agentguard.llm;

import java.util.Map;

/**
 * 工具定义（供应商无关）：由 MCP 的 tools/list 转换而来。
 *
 * @param name       合规化后的函数名（{@code ^[a-zA-Z0-9_-]+$}）
 * @param parameters JSON Schema
 */
public record LlmToolDef(String name, String description, Map<String, Object> parameters) {

    /** OpenAI / DeepSeek / 通义 / Kimi / 智谱等兼容协议 */
    public Map<String, Object> toOpenAi() {
        Map<String, Object> function = new java.util.LinkedHashMap<>();
        function.put("name", name);
        function.put("description", description);
        function.put("parameters", parameters);
        return Map.of("type", "function", "function", function);
    }

    /** Anthropic Messages API */
    public Map<String, Object> toAnthropic() {
        Map<String, Object> tool = new java.util.LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description);
        tool.put("input_schema", parameters);
        return tool;
    }
}
