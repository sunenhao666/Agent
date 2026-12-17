package com.agentguard.gateway.filter;

import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.risk.PiiDetector;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 响应脱敏过滤器：资源标记了 piiMasking 时，把返回给 Agent 的手机号/身份证/邮箱/银行卡打码。
 *
 * <p>这是"最小必要信息"原则的落地：Agent 只应拿到完成任务必需的数据，
 * 完整敏感信息留在业务系统内部，出问题也能在审计里追到。
 */
@Slf4j
@Component
public class MaskFilter implements GatewayFilter {

    @Override
    public int getOrder() {
        return 70;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        if (ctx.getResource() != null && ctx.getResource().isPiiMasking() && ctx.getResponseBody() != null) {
            String masked = PiiDetector.mask(ctx.getResponseBody());
            if (!masked.equals(ctx.getResponseBody())) {
                log.debug("响应已脱敏，requestId={}", ctx.getRequestId());
            }
            ctx.setResponseBody(masked);
        }
        return FilterResult.continueChain();
    }
}
