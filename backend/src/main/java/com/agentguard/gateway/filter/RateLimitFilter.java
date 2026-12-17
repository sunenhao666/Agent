package com.agentguard.gateway.filter;

import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.ratelimit.RateLimitResult;
import com.agentguard.ratelimit.RateLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 限流过滤器。限流维度 = Agent + 资源；上限取"策略条件声明值 / 资源默认值 / Agent 默认值"三者的最小值。
 */
@Component
@RequiredArgsConstructor
public class RateLimitFilter implements GatewayFilter {

    private final RateLimiter rateLimiter;

    @Override
    public int getOrder() {
        return 40;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        int limit = ctx.getResource().getMaxQps();
        if (ctx.getAgent().getMaxQps() > 0) {
            limit = Math.min(limit, ctx.getAgent().getMaxQps());
        }
        if (ctx.getQpsLimit() != null && ctx.getQpsLimit() > 0) {
            limit = Math.min(limit, ctx.getQpsLimit());
        }
        ctx.setQpsLimit(limit);

        String key = ctx.getAgent().getId() + ":" + ctx.getResourceCode();
        RateLimitResult result = rateLimiter.tryAcquire(key, limit);
        ctx.setRateLimitRemaining(result.remaining());
        if (!result.allowed()) {
            ctx.setBlockedBy("RATE_LIMIT");
            ctx.setDenyReason("触发限流：当前资源上限 " + limit + " QPS，请 " + result.retryAfterMs() + "ms 后重试");
            return FilterResult.reject(429, ctx.getDenyReason());
        }
        return FilterResult.continueChain();
    }
}
