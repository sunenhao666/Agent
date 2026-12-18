package com.agentguard.mcp;

import com.agentguard.common.IdUtils;
import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.entity.ToolResource;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.GatewayService;
import com.agentguard.repository.ToolResourceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * MCP（Model Context Protocol）Server：让任意支持 MCP 的客户端（Claude Desktop、Cursor、
 * 自研 Agent 框架）把 AgentGuard 当作工具服务器使用。
 *
 * <p>实现的是 MCP 里的 JSON-RPC 子集：initialize / tools/list / tools/call。
 * 故意不引入官方 SDK，原因有两个：
 * <ul>
 *     <li>tools/call 必须携带"调用方 Agent 的凭据"并走完整网关链路，
 *         自己实现才能精确控制这一步；</li>
 *     <li>面试时能讲清楚协议本身（JSON-RPC 2.0、tools/list 的 schema、isError 语义），
 *         而不是只会调 SDK。</li>
 * </ul>
 *
 * <p>安全要点：MCP 只是"换了个入口"，鉴权、策略、限流、风控、审计全部复用网关过滤器链，
 * 不会出现"绕过网关的后门"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpServerService {

    private static final String PROTOCOL_VERSION = "2024-11-05";

    private final ToolResourceRepository resourceRepository;
    private final GatewayService gatewayService;
    private final AgentGuardProperties properties;

    /**
     * 处理一条 JSON-RPC 请求。
     *
     * @param request    JSON-RPC 请求体
     * @param headers    调用方请求头（必须带 Agent 凭据）
     * @param clientIp   调用方来源
     * @return JSON-RPC 响应；通知类请求（无 id）返回 null
     */
    public Map<String, Object> handle(Map<String, Object> request, Map<String, String> headers, String clientIp) {
        Object id = request.get("id");
        String method = String.valueOf(request.getOrDefault("method", ""));
        @SuppressWarnings("unchecked")
        Map<String, Object> params = request.get("params") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();

        try {
            switch (method) {
                case "initialize":
                    return success(id, initializeResult());
                case "notifications/initialized":
                case "initialized":
                    return null;
                case "tools/list":
                    return success(id, Map.of("tools", listTools()));
                case "tools/call":
                    return success(id, callTool(params, headers, clientIp));
                case "ping":
                    return success(id, Map.of());
                default:
                    return error(id, -32601, "未实现的方法: " + method);
            }
        } catch (IllegalArgumentException e) {
            return error(id, -32602, e.getMessage());
        } catch (Exception e) {
            log.error("MCP 处理异常，method={}", method, e);
            return error(id, -32603, "内部错误: " + e.getMessage());
        }
    }

    private Map<String, Object> initializeResult() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", PROTOCOL_VERSION);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of(
                "name", properties.getMcp().getServerName(),
                "version", properties.getMcp().getServerVersion()));
        result.put("instructions", "所有工具调用都会经过 AgentGuard 网关：鉴权、策略、限流、风控、审计全部生效。"
                + "请在请求头携带 X-Agent-Key（ak_xxx:sk_xxx）或 Authorization: Bearer <token>。");
        return result;
    }

    /** 把已启用的资源暴露成 MCP 工具列表 */
    public List<Map<String, Object>> listTools() {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (ToolResource resource : resourceRepository.findAll()) {
            if (!resource.isEnabled()) {
                continue;
            }
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", resource.getCode());
            tool.put("description", (resource.getDescription() == null ? resource.getName() : resource.getDescription())
                    + "（风险等级 " + resource.getRiskLevel() + "，HTTP " + resource.getHttpMethod() + "）");
            tool.put("inputSchema", inputSchema(resource));
            tools.add(tool);
        }
        return tools;
    }

    private Map<String, Object> inputSchema(ToolResource resource) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", "object");
        payload.put("description", "转发给上游接口的 JSON 请求体");
        properties.put("payload", payload);
        schema.put("properties", properties);
        schema.put("required", List.of());
        schema.put("additionalProperties", false);
        return schema;
    }

    /**
     * 调用工具：组装上下文后交给网关处理，返回 MCP 约定的 content 结构。
     * 网关拒绝（401/403/429）时返回 isError=true，让模型知道"这次调用没成功、别再重试同样的操作"。
     */
    public Map<String, Object> callTool(Map<String, Object> params, Map<String, String> headers, String clientIp) {
        String name = params.get("name") == null ? null : String.valueOf(params.get("name"));
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("params.name 不能为空");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> arguments = params.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        Object payload = arguments.get("payload");
        String body = payload == null ? "{}" : (payload instanceof String s ? s : JsonUtils.toJson(payload));

        AgentContext ctx = new AgentContext();
        ctx.setRequestId(IdUtils.requestId());
        ctx.setMethod("POST");
        ctx.setPath("/gw/" + name);
        ctx.setResourceCode(name);
        ctx.setClientIp(clientIp == null ? "127.0.0.1" : clientIp);
        ctx.setBody(body);
        // 关键：把调用方的凭据原样交给网关，认证与授权判定仍然由网关完成
        Map<String, String> normalized = new LinkedHashMap<>();
        headers.forEach((k, v) -> normalized.put(k.toLowerCase(Locale.ROOT), v));
        ctx.setHeaders(normalized);

        ResponseEntity<String> response = gatewayService.handle(ctx);
        int status = response.getStatusCode().value();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", List.of(Map.of("type", "text", "text",
                response.getBody() == null ? "" : response.getBody())));
        result.put("isError", status >= 400);
        result.put("structuredContent", Map.of(
                "status", status,
                "decision", ctx.getDecision() == null ? "" : ctx.getDecision().name(),
                "blockedBy", ctx.getBlockedBy() == null ? "" : ctx.getBlockedBy(),
                "requestId", ctx.getRequestId()));
        return result;
    }

    private static Map<String, Object> success(Object id, Object result) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("result", result);
        return response;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", "2.0");
        response.put("id", id);
        response.put("error", Map.of("code", code, "message", message));
        return response;
    }
}
