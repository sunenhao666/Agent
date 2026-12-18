package com.agentguard.policy;

import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 策略引擎单元测试。引擎是纯函数，不依赖 Spring 上下文，所以测试又快又稳。
 */
class PolicyEngineTest {

    private final PolicyEngine engine = new PolicyEngine(null, new com.agentguard.config.AgentGuardProperties());

    private static Policy policy(String name, PolicyEffect effect, SubjectType subjectType,
                                 String subjectValue, String resourcePattern, String conditionsJson) {
        Policy p = new Policy();
        p.setId((long) name.hashCode());
        p.setName(name);
        p.setPriority(100);
        p.setEffect(effect);
        p.setSubjectType(subjectType);
        p.setSubjectValue(subjectValue);
        p.setResourcePattern(resourcePattern);
        p.setActions("invoke");
        p.setConditionsJson(conditionsJson);
        p.setEnabled(true);
        return p;
    }

    private static PolicyRequest request(String agentCode, Set<String> tags, String resource,
                                         String clientIp, String at) {
        return new PolicyRequest(agentCode, tags, resource, "invoke", clientIp, Instant.parse(at));
    }

    @Test
    @DisplayName("没有任何策略命中时默认拒绝（fail-closed）")
    void defaultDenyWhenNoPolicyMatched() {
        DecisionResult result = engine.evaluate(List.of(), request("bot", Set.of(), "weather.query",
                "127.0.0.1", "2026-12-17T02:00:00Z"));
        assertThat(result.decision()).isEqualTo(Decision.DENY);
        assertThat(result.reason()).contains("默认拒绝");
    }

    @Test
    @DisplayName("命中允许策略时放行")
    void allowWhenAllowPolicyMatched() {
        List<Policy> policies = List.of(policy("允许查天气", PolicyEffect.ALLOW, SubjectType.ANY, null,
                "weather.query", null));
        DecisionResult result = engine.evaluate(policies, request("bot", Set.of(), "weather.query",
                "127.0.0.1", "2026-12-17T02:00:00Z"));
        assertThat(result.decision()).isEqualTo(Decision.ALLOW);
        assertThat(result.matchedPolicies()).hasSize(1);
    }

    @Test
    @DisplayName("Deny 优先于 Allow：同时命中时拒绝")
    void denyOverridesAllow() {
        List<Policy> policies = List.of(
                policy("允许所有 CRM", PolicyEffect.ALLOW, SubjectType.ANY, null, "crm.*", null),
                policy("禁止退款", PolicyEffect.DENY, SubjectType.ANY, null, "payment.*", null),
                policy("禁止删除", PolicyEffect.DENY, SubjectType.ANY, null, "file.*", null));
        DecisionResult result = engine.evaluate(policies, request("bot", Set.of(), "payment.refund",
                "127.0.0.1", "2026-12-17T02:00:00Z"));
        assertThat(result.decision()).isEqualTo(Decision.DENY);
        assertThat(result.reason()).contains("禁止退款");
    }

    @Test
    @DisplayName("资源模式支持通配符：crm.* 与 *.read")
    void resourceGlobMatching() {
        List<Policy> policies = List.of(policy("CRM 只读", PolicyEffect.ALLOW, SubjectType.ANY, null,
                "crm.*,*.read", null));
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "crm.customer.read",
                "127.0.0.1", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.ALLOW);
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "order.create",
                "127.0.0.1", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.DENY);
    }

    @Test
    @DisplayName("主体匹配：指定 Agent 与标签")
    void subjectMatching() {
        List<Policy> policies = List.of(
                policy("客服专用", PolicyEffect.ALLOW, SubjectType.AGENT, "customer-service-bot",
                        "crm.customer.read", null),
                policy("内部 Agent", PolicyEffect.ALLOW, SubjectType.AGENT_TAG, "internal",
                        "knowledge.search", null));

        assertThat(engine.evaluate(policies, request("customer-service-bot", Set.of("production"),
                "crm.customer.read", "127.0.0.1", "2026-12-17T02:00:00Z")).decision())
                .isEqualTo(Decision.ALLOW);
        assertThat(engine.evaluate(policies, request("ops-agent", Set.of("production"),
                "crm.customer.read", "127.0.0.1", "2026-12-17T02:00:00Z")).decision())
                .isEqualTo(Decision.DENY);
        assertThat(engine.evaluate(policies, request("ops-agent", Set.of("internal"),
                "knowledge.search", "127.0.0.1", "2026-12-17T02:00:00Z")).decision())
                .isEqualTo(Decision.ALLOW);
    }

    @Test
    @DisplayName("条件：时间窗（北京时间工作日 09:00-18:00）")
    void timeWindowCondition() {
        String conditions = "{\"startTime\":\"09:00\",\"endTime\":\"18:00\",\"daysOfWeek\":[1,2,3,4,5]}";
        List<Policy> policies = List.of(policy("工作时间可用", PolicyEffect.ALLOW, SubjectType.ANY, null,
                "knowledge.search", conditions));

        // 2026-12-17 是周四，02:00Z = 北京时间 10:00 → 命中
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "knowledge.search",
                "127.0.0.1", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.ALLOW);
        // 13:00Z = 北京时间 21:00 → 不在时间窗
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "knowledge.search",
                "127.0.0.1", "2026-12-17T13:00:00Z")).decision()).isEqualTo(Decision.DENY);
        // 2026-12-19 是周六，即使时间在窗内也不命中
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "knowledge.search",
                "127.0.0.1", "2026-12-19T02:00:00Z")).decision()).isEqualTo(Decision.DENY);
    }

    @Test
    @DisplayName("条件：来源网段")
    void ipCondition() {
        String conditions = "{\"ipCidrs\":[\"10.0.0.0/8\",\"127.0.0.1/32\"]}";
        List<Policy> policies = List.of(policy("仅内网", PolicyEffect.ALLOW, SubjectType.ANY, null,
                "order.create", conditions));

        assertThat(engine.evaluate(policies, request("bot", Set.of(), "order.create",
                "10.1.2.3", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.ALLOW);
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "order.create",
                "8.8.8.8", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.DENY);
    }

    @Test
    @DisplayName("条件：多条允许策略的 QPS 上限取最小值")
    void qpsLimitTakesMinimum() {
        List<Policy> policies = List.of(
                policy("宽松", PolicyEffect.ALLOW, SubjectType.ANY, null, "weather.query",
                        "{\"maxQps\":100}"),
                policy("严格", PolicyEffect.ALLOW, SubjectType.ANY, null, "weather.*",
                        "{\"maxQps\":5}"));
        DecisionResult result = engine.evaluate(policies, request("bot", Set.of(), "weather.query",
                "127.0.0.1", "2026-12-17T02:00:00Z"));
        assertThat(result.decision()).isEqualTo(Decision.ALLOW);
        assertThat(result.qpsLimit()).isEqualTo(5);
    }

    @Test
    @DisplayName("停用的策略不参与判定")
    void disabledPolicyIgnored() {
        Policy p = policy("已停用", PolicyEffect.ALLOW, SubjectType.ANY, null, "weather.query", null);
        p.setEnabled(false);
        DecisionResult result = engine.evaluate(List.of(p), request("bot", Set.of(), "weather.query",
                "127.0.0.1", "2026-12-17T02:00:00Z"));
        assertThat(result.decision()).isEqualTo(Decision.DENY);
    }

    @Test
    @DisplayName("条件 JSON 非法时按无条件处理，不抛异常")
    void invalidConditionsJsonIsTolerated() {
        List<Policy> policies = List.of(policy("坏条件", PolicyEffect.ALLOW, SubjectType.ANY, null,
                "weather.query", "{not-json"));
        assertThat(engine.evaluate(policies, request("bot", Set.of(), "weather.query",
                "127.0.0.1", "2026-12-17T02:00:00Z")).decision()).isEqualTo(Decision.ALLOW);
    }
}
