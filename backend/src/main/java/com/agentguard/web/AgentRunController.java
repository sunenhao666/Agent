package com.agentguard.web;

import com.agentguard.agent.LlmAgentService;
import com.agentguard.common.ApiResponse;
import com.agentguard.common.BizException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 真实 Agent 演示入口。
 *
 * <p>请求头必须带 Agent 凭据：Agent 是"替谁干活"就用什么身份，
 * 平台不提供任何"超级权限"，这样越权尝试才会被网关拦下。
 */
@Tag(name = "Agent", description = "真实 LLM Agent（DeepSeek function calling + MCP 工具）")
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentRunController {

    private final LlmAgentService llmAgentService;

    @Operation(summary = "让 LLM Agent 执行一个任务",
            description = "需要请求头携带 X-Agent-Key；需要设置环境变量 DEEPSEEK_API_KEY")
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
                clientIp == null || clientIp.isBlank() ? request.getRemoteAddr() : clientIp.split(",")[0].trim()));
    }
}
