package com.agentguard.llm;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 模型发起的一次工具调用（供应商无关）。
 *
 * @param id            调用 ID，回传工具结果时要用它对齐
 * @param name          模型看到的函数名（已做合规化映射）
 * @param argumentsJson 参数 JSON 字符串
 */
public record LlmToolCall(String id, String name, String argumentsJson) {

    public Map<String, Object> toOpenAi() {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", name);
        function.put("arguments", argumentsJson == null ? "{}" : argumentsJson);
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("id", id);
        call.put("type", "function");
        call.put("function", function);
        return call;
    }
}
