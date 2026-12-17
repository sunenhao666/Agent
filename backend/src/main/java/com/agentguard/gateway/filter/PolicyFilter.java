package com.agentguard.gateway.filter;

import com.agentguard.domain.dto.AgentVO;
import com.agentguard.domain.enums.Decision;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.policy.DecisionResult;
import com.agentguard.policy.PolicyEngine;
import com.agentguard.policy.PolicyRequest;
import com.agentguard.risk.RiskService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;

/**
 * 策略过滤器：把请求交给策略引擎判定，并把"命中了哪些策略"记录到上下文。
 *
 * <p>被拒绝的调用会生成风险事件；短时间内越权次数过多会自动熔断该 Agent。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PolicyFilter implements GatewayFilter {

    private final PolicyEngine policyEngine;
    private final RiskService riskService;

    @Override
    public int getOrder() {
        return 30;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        PolicyRequest request = new PolicyRequest(
                ctx.getAgent().getCode(),
                new LinkedHashSet<>(AgentVO.splitTags(ctx.getAgent().getTags())),
                ctx.getResourceCode(),
                "invoke",
                ctx.getClientIp(),
                Instant.now());

        DecisionResult result = policyEngine.evaluate(request);
        ctx.setDecision(result.decision());
        ctx.setDenyReason(result.reason());
        ctx.setMatchedPolicyIds(result.matchedPolicies().stream().map(DecisionResult.PolicyMatch::id).toList());
        ctx.setQpsLimit(result.qpsLimit());

        if (result.decision() == Decision.DENY) {
            ctx.setBlockedBy("POLICY");
            riskService.onUnauthorizedAttempt(ctx.getAgent().getId(), ctx.getAgent().getName(),
                    ctx.getResourceCode(), ctx.getRequestId(), result.reason());
            log.info("策略拒绝: agent={}, resource={}, reason={}",
                    ctx.getAgent().getCode(), ctx.getResourceCode(), result.reason());
            return FilterResult.reject(403, result.reason());
        }
        return FilterResult.continueChain();
    }
}
