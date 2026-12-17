package com.agentguard.policy;

import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.PolicyEffect;

import java.util.List;

/**
 * 策略判定结果。
 *
 * @param decision       ALLOW / DENY
 * @param reason         人类可读的原因，会写进审计日志和响应头
 * @param matchedPolicies 命中的策略（按优先级排序）
 * @param qpsLimit       命中允许策略中声明的最严格 QPS 上限，可能为 null
 */
public record DecisionResult(
        Decision decision,
        String reason,
        List<PolicyMatch> matchedPolicies,
        Integer qpsLimit
) {
    public record PolicyMatch(Long id, String name, PolicyEffect effect, int priority, String resourcePattern) {
    }
}
