package com.agentguard.llm;

import java.util.List;

/**
 * 协议适配器：把归一化的对话模型翻译成某家供应商的 HTTP 协议，并把响应解析回来。
 *
 * <p>新增一个供应商 = 新增一个实现类 + 在 yml 里加一段配置，主循环（{@code LlmAgentService}）不用改。
 * 这是策略模式最典型的用法，也是这个项目里"可扩展性"最容易被面试官追问的地方。
 */
public interface LlmProtocolClient {

    /** 协议标识：openai / anthropic */
    String protocol();

    /**
     * 发起一轮对话。
     *
     * @param provider 供应商配置（含密钥、模型、baseUrl）
     * @param messages 对话历史（含工具结果）
     * @param tools    可用工具定义
     * @return 模型这一轮的输出（文本或工具调用）
     */
    ChatTurn chat(LlmProviderConfig provider, List<LlmMessage> messages, List<LlmToolDef> tools);
}
