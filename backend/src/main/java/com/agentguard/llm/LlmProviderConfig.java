package com.agentguard.llm;

/**
 * 一个已解析的模型供应商配置。
 *
 * @param name        供应商名（deepseek / openai / dashscope / anthropic ...）
 * @param protocol    协议：openai（兼容协议，默认）| anthropic
 * @param baseUrl     接口根地址
 * @param apiKey      密钥（只从环境变量注入，不进仓库）
 * @param model       默认模型名
 * @param temperature 采样温度
 * @param maxTokens   最大输出 token（Anthropic 必填，为空时用默认值）
 */
public record LlmProviderConfig(String name, String protocol, String baseUrl, String apiKey,
                                String model, double temperature, Integer maxTokens) {

    public static final String PROTOCOL_OPENAI = "openai";
    public static final String PROTOCOL_ANTHROPIC = "anthropic";

    public boolean isAnthropic() {
        return PROTOCOL_ANTHROPIC.equalsIgnoreCase(protocol);
    }

    /** 密钥与模型都齐了才算"可用"（本地 Ollama 也配一个占位 key） */
    public boolean configured() {
        return apiKey != null && !apiKey.isBlank() && model != null && !model.isBlank();
    }

    public LlmProviderConfig withModel(String override) {
        if (override == null || override.isBlank()) {
            return this;
        }
        return new LlmProviderConfig(name, protocol, baseUrl, apiKey, override, temperature, maxTokens);
    }
}
