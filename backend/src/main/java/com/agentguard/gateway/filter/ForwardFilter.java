package com.agentguard.gateway.filter;

import com.agentguard.config.AgentGuardProperties;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 转发过滤器：把通过所有检查的请求转发到真实上游，并记录上游耗时。
 *
 * <p>两个安全细节：
 * <ul>
 *     <li>剥离 Agent 的身份凭据（Authorization / X-Agent-Key 等），上游永远拿不到密钥</li>
 *     <li>可选的上游域名白名单，防止有人把资源上游地址配成内网服务造成 SSRF</li>
 * </ul>
 */
@Slf4j
@Component
public class ForwardFilter implements GatewayFilter {

    /** 绝不转发给上游的头 */
    private static final Set<String> BLOCKED_HEADERS = Set.of(
            "authorization", "x-agent-key", "x-api-key", "x-api-secret",
            "host", "content-length", "connection", "transfer-encoding", "cookie", "accept-encoding");

    private final AgentGuardProperties properties;
    private final RestClient restClient;

    public ForwardFilter(AgentGuardProperties properties) {
        this.properties = properties;
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getGateway().getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(properties.getGateway().getReadTimeoutMs()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public int getOrder() {
        return 60;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        String target = buildTargetUrl(ctx);
        String host = URI.create(target).getHost();
        List<String> allowed = properties.getGateway().getAllowedUpstreamHosts();
        if (allowed != null && !allowed.isEmpty() && !allowed.contains(host)) {
            ctx.setBlockedBy("GATEWAY");
            ctx.setDenyReason("上游域名不在白名单内: " + host);
            return FilterResult.reject(403, ctx.getDenyReason());
        }

        long start = System.nanoTime();
        try {
            HttpMethod method = HttpMethod.valueOf(ctx.getMethod().toUpperCase(Locale.ROOT));
            RestClient.RequestBodySpec spec = restClient.method(method).uri(URI.create(target));
            spec.headers(headers -> {
                for (Map.Entry<String, String> entry : ctx.getHeaders().entrySet()) {
                    String name = entry.getKey().toLowerCase(Locale.ROOT);
                    if (!BLOCKED_HEADERS.contains(name)) {
                        headers.set(entry.getKey(), entry.getValue());
                    }
                }
                headers.set("X-AgentGuard-Request-Id", ctx.getRequestId());
                headers.set("X-AgentGuard-Agent", ctx.getAgent().getCode());
            });

            String body = ctx.getBody();
            if (body != null && !body.isEmpty() && method != HttpMethod.GET && method != HttpMethod.HEAD) {
                spec.body(body);
            }

            String responseBody = spec.exchange((request, response) -> {
                ctx.setResponseStatus(response.getStatusCode().value());
                String contentType = response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE);
                if (contentType != null) {
                    ctx.getResponseHeaders().put(HttpHeaders.CONTENT_TYPE, contentType);
                }
                try (InputStream inputStream = response.getBody()) {
                    return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
                }
            });
            ctx.setResponseBody(responseBody);
            ctx.setUpstreamLatencyMs((System.nanoTime() - start) / 1_000_000);
            return FilterResult.continueChain();
        } catch (Exception e) {
            ctx.setUpstreamLatencyMs((System.nanoTime() - start) / 1_000_000);
            ctx.setBlockedBy("UPSTREAM");
            ctx.setDenyReason("上游服务调用失败: " + e.getMessage());
            log.warn("转发上游失败: target={}, error={}", target, e.toString());
            return FilterResult.reject(502, ctx.getDenyReason());
        }
    }

    private String buildTargetUrl(AgentContext ctx) {
        StringBuilder sb = new StringBuilder(ctx.getResource().getUpstreamUrl());
        String subPath = ctx.getSubPath();
        if (subPath != null && !subPath.isEmpty()) {
            if (sb.charAt(sb.length() - 1) == '/' && subPath.startsWith("/")) {
                sb.append(subPath.substring(1));
            } else {
                sb.append(subPath);
            }
        }
        if (ctx.getQueryString() != null && !ctx.getQueryString().isEmpty()) {
            sb.append('?').append(ctx.getQueryString());
        }
        return sb.toString();
    }
}
