package com.agentguard.risk;

import com.agentguard.domain.enums.RiskLevel;

import java.util.List;

/**
 * 风险判定结果。
 *
 * @param block  是否拦截本次请求
 * @param level  风险等级
 * @param hits   命中的规则编码
 * @param reason 拦截原因说明
 */
public record RiskVerdict(boolean block, RiskLevel level, List<String> hits, String reason) {
}
