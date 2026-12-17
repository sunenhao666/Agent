package com.agentguard.gateway.filter;

import com.agentguard.domain.entity.ToolResource;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.gateway.GatewayLookupCache;
import com.agentguard.repository.ToolResourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 资源解析过滤器：网关路径里的 resourceCode 必须对应一个已注册且启用的资源。
 *
 * <p>资源是典型的读多写少数据，走本地短 TTL 缓存（见 {@link GatewayLookupCache}）。
 */
@Component
@RequiredArgsConstructor
public class ResolveResourceFilter implements GatewayFilter {

    private final ToolResourceRepository resourceRepository;
    private final GatewayLookupCache lookupCache;

    @Override
    public int getOrder() {
        return 20;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        ToolResource resource = lookupCache.getResource(ctx.getResourceCode(),
                code -> resourceRepository.findByCode(code).orElse(null));
        if (resource == null) {
            ctx.setBlockedBy("GATEWAY");
            return FilterResult.reject(404, "资源未注册: " + ctx.getResourceCode());
        }
        if (!resource.isEnabled()) {
            ctx.setBlockedBy("GATEWAY");
            return FilterResult.reject(403, "资源已停用: " + ctx.getResourceCode());
        }
        ctx.setResource(resource);
        return FilterResult.continueChain();
    }
}
