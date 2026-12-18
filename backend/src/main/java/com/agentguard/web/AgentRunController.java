package com.agentguard.web;

import com.agentguard.agent.LlmAgentService;
import com.agentguard.common.ApiResponse;
import com.agentguard.common.BizException;
import com.agentguard.llm.LlmProviderRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 真实 Agent 演示入口。
 *
 * <p>请求头必须带 Agent 凭据：Agent 是"替谁干活"就用什么身份，
 * 平台不提供任何"超级权限"，这样越权尝试才会被网关拦下。
 */
@Tag(name = "Agent", description = "真实 LLM Agent（多供应商 function calling + MCP 工具）")
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentRunController {

    private final LlmAgentService llmAgentService;
    private final LlmProviderRegistry providerRegistry;

    @Operation(summary = "列出已配置的模型供应商",
            description = "只返回供应商名/协议/模型/是否已配置密钥，不会返回任何密钥")
    @GetMapping("/providers")
    public ApiResponse<List<LlmProviderRegistry.ProviderInfo>> providers() {
        return ApiResponse.ok(providerRegistry.list());
    }

    @Operation(summary = "让 LLM Agent 执行一个任务",
            description = "需要请求头携带 X-Agent-Key；body 可选 provider / model 指定模型供应商与模型")
    @PostMapping("/run")
    public ApiResponse<LlmAgentService.AgentRunResult> run(@RequestBody Map<String, String> body,
                                                           HttpServletRequest request) {
        String task = body.get("task");
        if (task == null || task.isBlank()) {
            throw BizException.badRequest("task 不能为空");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name));
        }
        String clientIp = request.getHeader("X-Forwarded-For");
        return ApiResponse.ok(llmAgentService.run(task, headers,
                clientIp == null || clientIp.isBlank() ? request.getRemoteAddr() : clientIp.split(",")[0].trim(),
                body.get("provider"), body.get("model")));
    }
}
