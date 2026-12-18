package com.agentguard.gateway;

import com.agentguard.common.IdUtils;
import com.agentguard.common.JsonUtils;
import com.agentguard.service.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网关核心：组装过滤器链并执行，最后写审计、组装响应。
 *
 * <p>设计要点：
 * <ul>
 *     <li>责任链：每个过滤器职责单一，新增能力只需加一个过滤器，不用改主流程（开闭原则）</li>
 *     <li>无论成功、拒绝还是异常，审计一定执行（finally 语义），保证"每次调用都有记录"</li>
 *     <li>响应头里带上判定过程（decision / blockedBy / 限流余量），便于调用方自诊断</li>
 * </ul>
 */
@Slf4j
@Service
public class GatewayService {

    private final List<GatewayFilter> filters;
    private final AuditService auditService;
    private final com.agentguard.observability.GatewayMetrics gatewayMetrics;
    private final org.springframework.beans.factory.ObjectProvider<io.micrometer.tracing.Tracer> tracerProvider;

    public GatewayService(List<GatewayFilter> filters, AuditService auditService,
                          com.agentguard.observability.GatewayMetrics gatewayMetrics,
                          org.springframework.beans.factory.ObjectProvider<io.micrometer.tracing.Tracer> tracerProvider) {
        this.filters = filters.stream()
                .sorted(Comparator.comparingInt(GatewayFilter::getOrder))
                .toList();
        this.auditService = auditService;
        this.gatewayMetrics = gatewayMetrics;
        this.tracerProvider = tracerProvider;
    }

    public ResponseEntity<String> handle(HttpServletRequest request, String resourceCode, byte[] body) {
        return handle(buildContext(request, resourceCode, body));
    }

    /**
     * 直接处理一个已组装好的上下文。
     * MCP Server 与 SDK 复用网关时走这个入口：它们不经过 Servlet，
     * 但鉴权、策略、限流、风控、审计一条都不少——这是"所有调用都必须过网关"的关键。
     */
    public ResponseEntity<String> handle(AgentContext ctx) {
        io.micrometer.tracing.Tracer tracer = tracerProvider.getIfAvailable();
        io.micrometer.tracing.Span span = tracer == null ? null
                : tracer.nextSpan().name("agentguard.gateway").tag("resource", String.valueOf(ctx.getResourceCode()));
        try (io.micrometer.tracing.Tracer.SpanInScope ignored =
                     span == null ? null : tracer.withSpan(span.start())) {
            return doHandle(ctx, span);
        } finally {
            if (span != null) {
                span.end();
            }
        }
    }

    private ResponseEntity<String> doHandle(AgentContext ctx, io.micrometer.tracing.Span span) {
        FilterResult rejection = null;
        try {
            for (GatewayFilter filter : filters) {
                FilterResult result = filter.apply(ctx);
                if (!result.proceed()) {
                    rejection = result;
                    break;
                }
            }
        } catch (Exception e) {
            log.error("网关处理异常，requestId={}", ctx.getRequestId(), e);
            ctx.setBlockedBy("GATEWAY");
            rejection = FilterResult.reject(500, "网关内部错误: " + e.getMessage());
        }

        if (rejection != null) {
            ctx.setResponseStatus(rejection.status());
            ctx.setDenyReason(rejection.reason());
            if (ctx.getBlockedBy() == null) {
                ctx.setBlockedBy("GATEWAY");
            }
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", rejection.status());
            error.put("message", rejection.reason());
            error.put("requestId", ctx.getRequestId());
            error.put("blockedBy", ctx.getBlockedBy());
            ctx.setResponseBody(JsonUtils.toJson(error));
            ctx.getResponseHeaders().put(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        }

        try {
            auditService.record(ctx);
        } catch (Exception e) {
            log.error("审计记录异常，requestId={}", ctx.getRequestId(), e);
        }

        try {
            gatewayMetrics.record(ctx);
        } catch (Exception e) {
            log.warn("记录网关指标失败，requestId={}", ctx.getRequestId(), e);
        }
        if (span != null) {
            span.tag("decision", ctx.getDecision() == null ? "UNKNOWN" : ctx.getDecision().name());
            span.tag("blocked_by", ctx.getBlockedBy() == null ? "NONE" : ctx.getBlockedBy());
            span.tag("status", String.valueOf(ctx.getResponseStatus()));
        }

        return buildResponse(ctx);
    }

    private AgentContext buildContext(HttpServletRequest request, String resourceCode, byte[] body) {
        AgentContext ctx = new AgentContext();
        ctx.setRequestId(IdUtils.requestId());
        ctx.setMethod(request.getMethod());
        ctx.setPath(request.getRequestURI());
        ctx.setQueryString(request.getQueryString());
        ctx.setResourceCode(resourceCode);
        ctx.setClientIp(resolveClientIp(request));
        ctx.setBody(body == null ? "" : new String(body, StandardCharsets.UTF_8));

        String prefix = "/gw/" + resourceCode;
        String uri = request.getRequestURI();
        ctx.setSubPath(uri.length() > prefix.length() ? uri.substring(prefix.length()) : "");

        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        while (names != null && names.hasMoreElements()) {
            String name = names.nextElement();
            headers.put(name.toLowerCase(java.util.Locale.ROOT), request.getHeader(name));
        }
        ctx.setHeaders(headers);
        return ctx;
    }

    /** 优先取 X-Forwarded-For 的第一段（真实客户端），否则取连接地址 */
    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }

    private ResponseEntity<String> buildResponse(AgentContext ctx) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Request-Id", ctx.getRequestId());
        headers.set("X-AgentGuard-Decision", ctx.getDecision().name());
        if (ctx.getBlockedBy() != null) {
            headers.set("X-AgentGuard-Blocked-By", ctx.getBlockedBy());
        }
        if (ctx.getQpsLimit() != null) {
            headers.set("X-RateLimit-Limit", String.valueOf(ctx.getQpsLimit()));
        }
        if (ctx.getRateLimitRemaining() != null) {
            headers.set("X-RateLimit-Remaining", String.valueOf(ctx.getRateLimitRemaining()));
        }
        String contentType = ctx.getResponseHeaders().get(HttpHeaders.CONTENT_TYPE);
        // 过滤器额外塞进来的响应头（例如审批单号 X-AgentGuard-Approval-Id）要原样带给调用方
        ctx.getResponseHeaders().forEach((name, value) -> {
            if (!HttpHeaders.CONTENT_TYPE.equalsIgnoreCase(name)) {
                headers.set(name, value);
            }
        });
        headers.setContentType(contentType == null ? MediaType.APPLICATION_JSON : MediaType.parseMediaType(contentType));
        return ResponseEntity.status(ctx.getResponseStatus())
                .headers(headers)
                .body(ctx.getResponseBody() == null ? "" : ctx.getResponseBody());
    }
}
