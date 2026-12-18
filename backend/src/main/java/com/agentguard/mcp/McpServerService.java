package com.agentguard.mcp;

import com.agentguard.common.BizException;
import com.agentguard.common.IdUtils;
import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.entity.ToolResource;
import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.GatewayService;
import com.agentguard.repository.CredentialRepository;
import com.agentguard.repository.ToolResourceRepository;
import com.agentguard.security.JwtService;
import com.agentguard.security.ScopeUtils;
import io.jsonwebtoken.Claims;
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
import java.util.Set;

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
    private final CredentialRepository credentialRepository;
    private final JwtService jwtService;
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
                    return success(id, Map.of("tools", listTools(headers)));
                case "tools/call":
                    return success(id, callTool(params, headers, clientIp));
                case "ping":
                    return success(id, Map.of());
                default:
                    return error(id, -32601, "未实现的方法: " + method);
            }
        } catch (IllegalArgumentException e) {
            return error(id, -32602, e.getMessage());
        } catch (BizException e) {
            // JSON-RPC 规定 -32000 ~ -32099 为服务端自定义错误：这里表示"需要凭据/凭据无效"
            return error(id, -32001, e.getMessage());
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

    /**
     * 把已启用的资源暴露成 MCP 工具列表，<b>并按调用方的授权范围过滤</b>。
     *
     * <p>为什么必须过滤：
     * <ul>
     *     <li>不过滤等于把平台完整的资源目录（含高危资源名、风险等级、HTTP 方法）泄露给任何持有凭据的 Agent；</li>
     *     <li>模型看到一堆它永远调不通的工具，会反复尝试、浪费 token，甚至被诱导去"试探"越权资源。</li>
     * </ul>
     *
     * <p>注意这里的定位：过滤只是<b>可见性收敛</b>（少给模型看它调不到的东西），
     * 真正的授权判定仍然在网关的认证过滤器里按 scope 严格执行 —— 即便客户端伪造工具名，
     * tools/call 照样会被 403 拦下。
     *
     * @param headers 调用方请求头，必须携带 X-Agent-Key 或 Bearer 令牌
     */
    public List<Map<String, Object>> listTools(Map<String, String> headers) {
        Set<String> scopes = resolveScopes(headers);
        List<Map<String, Object>> tools = new ArrayList<>();
        for (ToolResource resource : resourceRepository.findAll()) {
            if (!resource.isEnabled() || !visible(scopes, resource.getCode())) {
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

    private static boolean visible(Set<String> scopes, String code) {
        return scopes.contains("*") || scopes.contains(code) || scopes.contains("resource:" + code);
    }

    /**
     * 从请求头解析调用方的授权范围。
     *
     * <p>这里<b>不校验密钥</b>（也没有必要）：用途只是决定"把哪些工具列给模型看"，
     * 真正的身份校验在 tools/call 走网关时完成。凭据不存在或已失效时直接按未授权处理。
     */
    private Set<String> resolveScopes(Map<String, String> headers) {
        Map<String, String> normalized = new LinkedHashMap<>();
        if (headers != null) {
            headers.forEach((k, v) -> normalized.put(k.toLowerCase(Locale.ROOT), v));
        }
        String agentKey = normalized.get("x-agent-key");
        if (agentKey != null && agentKey.contains(":")) {
            String keyId = agentKey.split(":", 2)[0].trim();
            Credential credential = credentialRepository.findByKeyId(keyId).orElse(null);
            if (credential == null || credential.getStatus() != CredentialStatus.ACTIVE) {
                throw BizException.unauthorized("凭据无效或已失效，无法列出工具");
            }
            return ScopeUtils.parse(credential.getScopes());
        }
        String authorization = normalized.get("authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                Claims claims = jwtService.parseAgentToken(authorization.substring(7).trim());
                String keyId = claims.get("keyId", String.class);
                Credential credential = keyId == null ? null : credentialRepository.findByKeyId(keyId).orElse(null);
                if (credential == null || credential.getStatus() != CredentialStatus.ACTIVE) {
                    throw BizException.unauthorized("令牌对应的凭据已失效");
                }
                return ScopeUtils.effective(jwtService.readStringList(claims, "scopes"), credential.getScopes());
            } catch (BizException e) {
                throw e;
            } catch (Exception e) {
                throw BizException.unauthorized("访问令牌无效、已过期或已被吊销");
            }
        }
        throw BizException.unauthorized("tools/list 需要携带 Agent 凭据：X-Agent-Key（ak:sk）或 Authorization: Bearer <token>");
    }

    /**
     * 工具入参 schema。
     *
     * <p>优先用资源上配置的 {@code inputSchemaJson}（这样模型才知道每个工具该传什么字段）；
     * 没配就退化成通用的 {@code payload} 兜底 schema —— 兜底只能保证"能调通"，
     * 模型只能靠 description 猜参数，工具一多就会传错。
     */
    private Map<String, Object> inputSchema(ToolResource resource) {
        String json = resource.getInputSchemaJson();
        if (json != null && !json.isBlank()) {
            try {
                Object parsed = JsonUtils.mapper().readValue(json, Object.class);
                if (parsed instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> schema = (Map<String, Object>) map;
                    return schema;
                }
                log.warn("资源 {} 的 inputSchemaJson 不是 JSON 对象，改用兜底 schema", resource.getCode());
            } catch (Exception e) {
                log.warn("资源 {} 的 inputSchemaJson 解析失败，改用兜底 schema: {}", resource.getCode(), e.getMessage());
            }
        }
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
        // 兼容两种入参风格：
        //   1) 资源配了真实 schema（模型按字段名传，如 {"city":"Beijing"}）→ 整个 arguments 就是请求体；
        //   2) 资源没配 schema（兜底 schema 只有 payload）→ 取 arguments.payload。
        Object payload = arguments.containsKey("payload") ? arguments.get("payload") : arguments;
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
