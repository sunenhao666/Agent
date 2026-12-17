package com.agentguard.gateway;

/**
 * 网关过滤器（责任链模式）。每个过滤器只做一件事，按 getOrder() 从小到大依次执行。
 *
 * <p>链路顺序：
 * <ol>
 *     <li>10 AuthenticateFilter —— 你是谁？（API Key 或短期令牌）</li>
 *     <li>20 ResolveResourceFilter —— 你要调什么？（资源是否注册、是否启用）</li>
 *     <li>30 PolicyFilter —— 你有权调吗？（策略引擎）</li>
 *     <li>40 RateLimitFilter —— 你调太快了吗？（令牌桶）</li>
 *     <li>50 RiskFilter —— 这次调用危险吗？（注入检测、敏感参数、高频）</li>
 *     <li>60 ForwardFilter —— 转发到真实上游</li>
 *     <li>70 MaskFilter —— 响应脱敏</li>
 * </ol>
 */
public interface GatewayFilter {

    int getOrder();

    FilterResult apply(AgentContext context);
}
