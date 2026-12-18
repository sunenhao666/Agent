package com.agentguard.web;

import com.agentguard.mcp.McpServerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * MCP 入口：POST /mcp，body 为 JSON-RPC 2.0。
 *
 * <p>示例：
 * <pre>
 * curl -X POST http://localhost:8080/mcp \
 *   -H "X-Agent-Key: ak_xxx:sk_xxx" \
 *   -H "Content-Type: application/json" \
 *   -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
 * </pre>
 */
@Tag(name = "MCP", description = "Model Context Protocol 服务端（JSON-RPC）")
@RestController
@RequiredArgsConstructor
public class McpController {

    private final McpServerService mcpServerService;

    @Operation(summary = "MCP JSON-RPC 入口",
            description = "支持 initialize / tools/list / tools/call；工具调用会完整经过网关鉴权与审计")
    @PostMapping("/mcp")
    public ResponseEntity<Map<String, Object>> handle(@RequestBody Map<String, Object> body,
                                                      HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name.toLowerCase(Locale.ROOT), request.getHeader(name));
        }
        Map<String, Object> response = mcpServerService.handle(body, headers, resolveClientIp(request));
        if (response == null) {
            // 通知类请求不需要响应体
            return ResponseEntity.accepted().build();
        }
        return ResponseEntity.ok(response);
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
