package com.agentguard.llm;

import java.util.List;

/**
 * 一轮模型输出的归一化结果：要么直接给文本答案，要么要求调用工具。
 */
public record ChatTurn(String content, List<LlmToolCall> toolCalls) {

    public boolean wantsTools() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
