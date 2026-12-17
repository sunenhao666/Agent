package com.agentguard.gateway.filter;

import com.agentguard.domain.enums.RiskLevel;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.risk.RiskService;
import com.agentguard.risk.RiskVerdict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 风控过滤器：识别提示词/命令注入、敏感参数、高频调用。
 *
 * <p>注意风控在策略之后：先确认"你有权调用"，再判断"这次调用本身是否危险"。
 * 命中拦截规则时写风险事件；仅命中告警规则（低风险）时只记录不拦截。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RiskFilter implements GatewayFilter {

    private final RiskService riskService;

    @Override
    public int getOrder() {
        return 50;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        RiskVerdict verdict = riskService.inspect(ctx.getBody(), ctx.getQueryString(),
                ctx.getAgent().getId(), ctx.getResource().getRiskLevel());
        ctx.setRiskLevel(verdict.level());
        ctx.setRiskRules(verdict.hits());

        if (verdict.block()) {
            ctx.setBlockedBy("RISK");
            ctx.setDenyReason(verdict.reason());
            riskService.recordEvent(ctx.getAgent().getId(), ctx.getAgent().getName(),
                    verdict.hits().isEmpty() ? "RISK_BLOCK" : verdict.hits().get(0),
                    verdict.level(), "危险调用被拦截", verdict.reason(),
                    ctx.getRequestId(), ctx.getResourceCode());
            log.warn("风控拦截: agent={}, resource={}, rules={}, reason={}",
                    ctx.getAgent().getCode(), ctx.getResourceCode(), verdict.hits(), verdict.reason());
            return FilterResult.reject(403, verdict.reason());
        }

        if (!verdict.hits().isEmpty() && verdict.level().atLeast(RiskLevel.MEDIUM)) {
            riskService.recordEvent(ctx.getAgent().getId(), ctx.getAgent().getName(),
                    verdict.hits().get(0), verdict.level(), "可疑调用（未拦截）",
                    "命中规则: " + String.join(",", verdict.hits()),
                    ctx.getRequestId(), ctx.getResourceCode());
        }
        return FilterResult.continueChain();
    }
}
