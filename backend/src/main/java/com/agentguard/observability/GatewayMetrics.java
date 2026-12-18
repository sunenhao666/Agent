package com.agentguard.observability;

import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.GatewayLookupCache;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 网关自定义指标（Prometheus 抓取 /actuator/prometheus）。
 *
 * <p>为什么不能只看 JVM 指标：网关的核心问题是"谁在调什么、被谁拦了、慢在哪"，
 * 这些必须从业务维度打点，否则 Grafana 上只能看到一堆 HTTP 状态码。
 *
 * <p>指标设计遵循"低基数"原则：标签只用 resource / decision / blockedBy，
 * 不把 requestId、agentName 这类高基数字段放进标签，否则时间序列会爆炸。
 */
@Component
@RequiredArgsConstructor
public class GatewayMetrics {

    private final MeterRegistry meterRegistry;
    private final GatewayLookupCache lookupCache;

    /** 注册缓存命中率仪表盘：验证"热路径缓存到底有没有起作用" */
    @jakarta.annotation.PostConstruct
    public void registerCacheGauges() {
        Gauge.builder("agentguard.cache.hit.ratio", lookupCache.resourceCache(),
                        cache -> cache.stats().hitRate())
                .tag("cache", "resource")
                .register(meterRegistry);
        Gauge.builder("agentguard.cache.hit.ratio", lookupCache.credentialCache(),
                        cache -> cache.stats().hitRate())
                .tag("cache", "credential")
                .register(meterRegistry);
        Gauge.builder("agentguard.cache.hit.ratio", lookupCache.agentCache(),
                        cache -> cache.stats().hitRate())
                .tag("cache", "agent")
                .register(meterRegistry);
    }

    public void record(AgentContext ctx) {
        String resource = ctx.getResourceCode() == null ? "unknown" : ctx.getResourceCode();
        String decision = ctx.getDecision() == null ? "UNKNOWN" : ctx.getDecision().name();
        String blockedBy = ctx.getBlockedBy() == null ? "NONE" : ctx.getBlockedBy();

        Counter.builder("agentguard.gateway.calls")
                .description("网关调用次数")
                .tag("resource", resource)
                .tag("decision", decision)
                .tag("blocked_by", blockedBy)
                .register(meterRegistry)
                .increment();

        Timer.builder("agentguard.gateway.latency")
                .description("网关端到端耗时")
                .tag("resource", resource)
                .tag("decision", decision)
                .register(meterRegistry)
                .record(Duration.ofMillis(Math.max(ctx.elapsedMillis(), 0)));

        if (ctx.getUpstreamLatencyMs() > 0) {
            Timer.builder("agentguard.gateway.upstream.latency")
                    .description("上游转发耗时")
                    .tag("resource", resource)
                    .register(meterRegistry)
                    .record(ctx.getUpstreamLatencyMs(), TimeUnit.MILLISECONDS);
        }
    }
}
