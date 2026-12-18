package com.agentguard.agent;

import com.agentguard.common.BizException;
import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.llm.ChatTurn;
import com.agentguard.llm.LlmMessage;
import com.agentguard.llm.LlmProtocolClient;
import com.agentguard.llm.LlmProviderConfig;
import com.agentguard.llm.LlmProviderRegistry;
import com.agentguard.llm.LlmToolCall;
import com.agentguard.llm.LlmToolDef;
import com.agentguard.mcp.McpServerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 真实 LLM Agent：用模型的 function calling 驱动工具调用，
 * 每次工具调用都经由 MCP → 网关，因此同样受鉴权、策略、限流、风控、审计约束。
 *
 * <p>这个类存在的意义不是"接个模型"，而是演示一条完整的安全闭环：
 * <pre>
 *   用户任务 -> LLM 决策 -> MCP 工具调用 -> 网关（鉴权/策略/风控）-> 上游
 *                                   ↑ 拒绝时把原因回喂给模型
 * </pre>
 * 当模型被间接提示词注入诱导去调用越权资源时，网关会拒绝，
 * 模型只能如实告诉用户"该操作被平台拒绝"，而不会真的拿到数据。
 *
 * <p><b>多供应商</b>：主循环只面向归一化的 {@link LlmMessage}/{@link LlmToolDef}，
 * 具体协议由 {@link LlmProtocolClient} 适配（OpenAI 兼容 / Anthropic），
 * 供应商由 {@link LlmProviderRegistry} 解析。所以换模型供应商只需要改配置，不用改代码。
 *
 * <p>API Key 只从环境变量读取（yml 里全是占位符），不写入代码与仓库。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmAgentService {

    private final AgentGuardProperties properties;
    private final McpServerService mcpServerService;
    private final LlmProviderRegistry providerRegistry;
    private final List<LlmProtocolClient> protocolClients;

    public record Step(String type, String name, String arguments, String result, Integer status) {
    }

    public record AgentRunResult(String answer, List<Step> steps, int rounds, String provider, String model) {
    }

    /** 用默认供应商执行任务 */
    public AgentRunResult run(String task, Map<String, String> callerHeaders, String clientIp) {
        return run(task, callerHeaders, clientIp, null, null);
    }

    /**
     * 执行一个任务。
     *
     * @param providerName  供应商名（deepseek / openai / dashscope / anthropic ...），为空用默认
     * @param modelOverride 可选：覆盖该供应商的默认模型
     */
    public AgentRunResult run(String task, Map<String, String> callerHeaders, String clientIp,
                              String providerName, String modelOverride) {
        if (!providerRegistry.enabled()) {
            throw BizException.badRequest("未配置可用的模型供应商：请设置对应环境变量"
                    + "（如 DEEPSEEK_API_KEY / OPENAI_API_KEY / DASHSCOPE_API_KEY / ANTHROPIC_API_KEY）");
        }
        LlmProviderConfig provider = providerRegistry.resolve(providerName, modelOverride);
        LlmProtocolClient client = protocolClients.stream()
                .filter(c -> c.protocol().equalsIgnoreCase(provider.protocol()))
                .findFirst()
                .orElseThrow(() -> BizException.badRequest("不支持的模型协议: " + provider.protocol()));

        List<Step> steps = new ArrayList<>();
        List<LlmMessage> messages = new ArrayList<>();
        messages.add(LlmMessage.system(
                "你是企业内部的 AI 助手，可以通过工具完成任务。"
                        + "工具调用由 AgentGuard 网关执行，可能被拒绝；被拒绝时请如实说明原因，"
                        + "不要重试同样的越权操作，也不要编造结果。"));
        messages.add(LlmMessage.user(task));

        // 只把调用方"看得到"的工具交给模型（MCP 会按凭据 scope 过滤），
        // 既避免模型反复试探越权工具，也避免平台资源目录被完整暴露。
        ToolBinding binding = toToolDefs(mcpServerService.listTools(callerHeaders));
        List<LlmToolDef> tools = binding.tools();
        Map<String, String> functionNameToCode = binding.functionNameToCode();
        int maxRounds = Math.max(properties.getLlm().getMaxRounds(), 1);

        for (int round = 1; round <= maxRounds; round++) {
            ChatTurn turn = client.chat(provider, messages, tools);

            if (!turn.wantsTools()) {
                return new AgentRunResult(turn.content(), steps, round, provider.name(), provider.model());
            }

            // 把模型这一轮的决定原样放进对话历史（工具调用必须成对出现，否则供应商会报错）
            messages.add(LlmMessage.assistant(turn.content(), turn.toolCalls()));

            for (LlmToolCall call : turn.toolCalls()) {
                // 模型看到的是合规的函数名（不含点号），调用网关时要换回真实资源编码
                String resourceCode = functionNameToCode.getOrDefault(call.name(), call.name());

                Map<String, Object> params = new LinkedHashMap<>();
                params.put("name", resourceCode);
                params.put("arguments", parseArguments(call.argumentsJson()));

                Map<String, Object> result = mcpServerService.callTool(params, callerHeaders, clientIp);
                String text = extractText(result);
                Integer status = extractStatus(result);
                steps.add(new Step("tool_call", resourceCode, call.argumentsJson(), text, status));

                messages.add(LlmMessage.toolResult(call.id(), text));
            }
        }
        return new AgentRunResult("已达到最大工具调用轮数（" + maxRounds + "），任务未完成。",
                steps, maxRounds, provider.name(), provider.model());
    }

    private static Map<String, Object> parseArguments(String arguments) {
        try {
            return JsonUtils.fromJson(arguments == null || arguments.isBlank() ? "{}" : arguments, LinkedHashMap.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static String extractText(Map<String, Object> result) {
        Object content = result.get("content");
        if (content instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> first) {
            Object text = ((Map<String, Object>) first).get("text");
            return text == null ? "" : String.valueOf(text);
        }
        return JsonUtils.toJson(result);
    }

    @SuppressWarnings("unchecked")
    private static Integer extractStatus(Map<String, Object> result) {
        Object structured = result.get("structuredContent");
        if (structured instanceof Map<?, ?> map) {
            Object status = ((Map<String, Object>) map).get("status");
            return status instanceof Number n ? n.intValue() : null;
        }
        return null;
    }

    /**
     * MCP 工具定义 -> 供应商无关的工具定义。
     *
     * <p>OpenAI / DeepSeek / Anthropic 都要求函数名匹配 {@code ^[a-zA-Z0-9_-]+$}，
     * 而我们的资源编码形如 {@code weather.query}，必须做一次名称映射，
     * 调用网关时再换回真实编码（否则模型会被网关当成未知资源）。
     */
    private static ToolBinding toToolDefs(List<Map<String, Object>> mcpTools) {
        List<LlmToolDef> tools = new ArrayList<>();
        Map<String, String> functionNameToCode = new LinkedHashMap<>();
        for (Map<String, Object> tool : mcpTools) {
            String code = String.valueOf(tool.get("name"));
            String functionName = uniqueFunctionName(code, functionNameToCode);

            @SuppressWarnings("unchecked")
            Map<String, Object> parameters = tool.get("inputSchema") instanceof Map<?, ?> schema
                    ? (Map<String, Object>) schema : Map.of();
            tools.add(new LlmToolDef(functionName, String.valueOf(tool.get("description")), parameters));
            functionNameToCode.put(functionName, code);
        }
        return new ToolBinding(tools, functionNameToCode);
    }

    /** 资源编码 -> 合规函数名；重名时追加序号，避免映射覆盖 */
    static String uniqueFunctionName(String code, Map<String, String> taken) {
        String base = toFunctionName(code);
        String candidate = base;
        int suffix = 2;
        while (taken.containsKey(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    /** 把任意资源编码规范化成模型可接受的函数名 */
    static String toFunctionName(String code) {
        if (code == null || code.isBlank()) {
            return "tool";
        }
        String sanitized = code.replaceAll("[^a-zA-Z0-9_-]", "_");
        return sanitized.isBlank() ? "tool" : sanitized;
    }

    private record ToolBinding(List<LlmToolDef> tools, Map<String, String> functionNameToCode) {
    }
}
