package com.agentguard.gateway.filter;

import com.agentguard.domain.entity.ToolResource;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.repository.ToolResourceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 资源解析过滤器：网关路径里的 resourceCode 必须对应一个已注册且启用的资源。
 */
@Component
@RequiredArgsConstructor
public class ResolveResourceFilter implements GatewayFilter {

    private final ToolResourceRepository resourceRepository;

    @Override
    public int getOrder() {
        return 20;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        Optional<ToolResource> resource = resourceRepository.findByCode(ctx.getResourceCode());
        if (resource.isEmpty()) {
            ctx.setBlockedBy("GATEWAY");
            return FilterResult.reject(404, "资源未注册: " + ctx.getResourceCode());
        }
        if (!resource.get().isEnabled()) {
            ctx.setBlockedBy("GATEWAY");
            return FilterResult.reject(403, "资源已停用: " + ctx.getResourceCode());
        }
        ctx.setResource(resource.get());
        return FilterResult.continueChain();
    }
}
