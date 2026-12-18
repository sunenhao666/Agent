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
import java.util.concurrent.ConcurrentHashMap;

/**
 * 转发过滤器：把通过所有检查的请求转发到真实上游，并记录上游耗时。
 *
 * <p>三个安全/可靠性细节：
 * <ul>
 *     <li>剥离 Agent 的身份凭据（Authorization / X-Agent-Key 等），上游永远拿不到密钥</li>
 *     <li>可选的上游域名白名单，防止有人把资源上游地址配成内网服务造成 SSRF</li>
 *     <li>超时按<b>资源</b>配置生效（{@code tool_resource.timeout_ms}），慢上游不会拖垮整个网关</li>
 * </ul>
 */
@Slf4j
@Component
public class ForwardFilter implements GatewayFilter {

    /** 绝不转发给上游的头 */
    private static final Set<String> BLOCKED_HEADERS = Set.of(
            "authorization", "x-agent-key", "x-api-key", "x-api-secret",
            "host", "content-length", "connection", "transfer-encoding", "cookie", "accept-encoding");

    /** 资源级超时的取值范围保护（毫秒） */
    private static final int MIN_TIMEOUT_MS = 100;
    private static final int MAX_TIMEOUT_MS = 60_000;

    private final AgentGuardProperties properties;
    private final HttpClient httpClient;
    private final RestClient defaultClient;
    /** 按读超时缓存 RestClient：不同资源可以有不同的超时，且避免每次请求都新建连接池 */
    private final Map<Integer, RestClient> clientsByTimeout = new ConcurrentHashMap<>();

    public ForwardFilter(AgentGuardProperties properties) {
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getGateway().getConnectTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.defaultClient = buildClient(properties.getGateway().getReadTimeoutMs());
        List<String> allowed = properties.getGateway().getAllowedUpstreamHosts();
        if (allowed == null || allowed.isEmpty()) {
            log.warn("agentguard.gateway.allowed-upstream-hosts 为空：未启用上游域名白名单，"
                    + "资源上游地址可被配置为任意 http(s) 地址（含内网/云元数据地址），存在 SSRF 风险。"
                    + "生产环境请显式配置白名单。");
        }
    }

    private RestClient buildClient(int readTimeoutMs) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    /** 取该资源应使用的 RestClient：资源未配置或与全局一致时用默认实例 */
    private RestClient clientFor(int resourceTimeoutMs) {
        int global = properties.getGateway().getReadTimeoutMs();
        int timeout = resourceTimeoutMs <= 0 ? global : Math.min(Math.max(resourceTimeoutMs, MIN_TIMEOUT_MS), MAX_TIMEOUT_MS);
        if (timeout == global) {
            return defaultClient;
        }
        return clientsByTimeout.computeIfAbsent(timeout, this::buildClient);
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
            RestClient client = clientFor(ctx.getResource() == null ? 0 : ctx.getResource().getTimeoutMs());
            RestClient.RequestBodySpec spec = client.method(method).uri(URI.create(target));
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
