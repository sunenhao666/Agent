package com.agentguard.domain.dto;

import com.agentguard.domain.enums.Decision;

import java.util.List;

/**
 * 策略判定结果：不仅给结论，还给出命中了哪些策略、为什么，方便排障与解释。
 */
public record PolicyEvaluateResponse(
        Decision decision,
        String reason,
        List<MatchedPolicy> matchedPolicies,
        Integer qpsLimit,
        String evaluatedAt
) {
    public record MatchedPolicy(Long id, String name, String effect, int priority, String resourcePattern) {
    }
}
