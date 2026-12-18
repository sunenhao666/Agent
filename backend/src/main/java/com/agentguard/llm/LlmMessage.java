package com.agentguard.llm;

import java.util.List;
import java.util.Map;

/**
 * 与供应商无关的对话消息模型。
 *
 * <p>不同厂商的协议细节（OpenAI 的 {@code tool_calls} / Anthropic 的 {@code tool_use} block）差别很大，
 * 但"系统提示 + 用户任务 + 模型决定 + 工具结果"这个骨架是一样的。
 * 先归一化成这层模型，再由各协议适配器翻译成对方要的 JSON，
 * 这样新增一个供应商只需要写一个适配器，不用动 Agent 主循环。
 */
public record LlmMessage(String role, String content, List<LlmToolCall> toolCalls, String toolCallId) {

    public static LlmMessage system(String content) {
        return new LlmMessage("system", content, List.of(), null);
    }

    public static LlmMessage user(String content) {
        return new LlmMessage("user", content, List.of(), null);
    }

    public static LlmMessage assistant(String content, List<LlmToolCall> toolCalls) {
        return new LlmMessage("assistant", content, toolCalls == null ? List.of() : toolCalls, null);
    }

    /** 工具执行结果：回喂给模型，让它知道"这次调用拿到了什么 / 被拒了为什么" */
    public static LlmMessage toolResult(String toolCallId, String content) {
        return new LlmMessage("tool", content, List.of(), toolCallId);
    }

    /** OpenAI 兼容协议需要的字段名映射 */
    public Map<String, Object> toOpenAi() {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("role", role);
        // 部分供应商不接受 null content，统一给空串
        map.put("content", content == null ? "" : content);
        if (toolCalls != null && !toolCalls.isEmpty()) {
            map.put("tool_calls", toolCalls.stream().map(LlmToolCall::toOpenAi).toList());
        }
        if (toolCallId != null) {
            map.put("tool_call_id", toolCallId);
        }
        return map;
    }
}
