package com.agentguard.web;

import com.agentguard.config.InstanceInfo;
import com.agentguard.gateway.GatewayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * 统一网关入口。Agent 调用的所有工具都从这里进：
 * <pre>
 * POST /gw/weather.query
 * X-Agent-Key: ak_xxx:sk_xxx
 * {"city":"Beijing"}
 * </pre>
 */
@Tag(name = "Gateway", description = "Agent 调用网关（需 Agent 凭据）")
@RestController
@RequiredArgsConstructor
public class GatewayController {

    private final GatewayService gatewayService;

    @Operation(summary = "通过网关调用受保护资源",
            description = "请求头需携带 X-Agent-Key: ak_xxx:sk_xxx 或 Authorization: Bearer <agent token>")
    @RequestMapping(value = {"/gw/{resourceCode}", "/gw/{resourceCode}/**"},
            method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT,
                    RequestMethod.PATCH, RequestMethod.DELETE})
    public ResponseEntity<String> proxy(@PathVariable String resourceCode, HttpServletRequest request)
            throws IOException {
        byte[] body = request.getInputStream().readAllBytes();
        ResponseEntity<String> response = gatewayService.handle(request, resourceCode, body);
        // 回带实例标识：多实例验证（全局限流、策略一致性）时靠它判断请求落在哪个节点
        return ResponseEntity.status(response.getStatusCode())
                .headers(response.getHeaders())
                .header("X-AgentGuard-Instance", InstanceInfo.id())
                .body(response.getBody());
    }
}
