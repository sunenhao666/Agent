package com.agentguard.policy;

import com.agentguard.common.JsonUtils;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 策略引擎（核心）。
 *
 * <p>判定流程：
 * <ol>
 *     <li>遍历所有启用的策略，依次匹配 主体 → 资源 → 动作 → 条件</li>
 *     <li>命中的策略里只要有一条 DENY，最终就是 DENY（Deny 优先，避免"允许规则被绕过"）</li>
 *     <li>没有任何 DENY 命中，但有 ALLOW 命中 → ALLOW</li>
 *     <li>一条都没命中 → 默认 DENY（fail-closed：默认拒绝比默认放行安全）</li>
 * </ol>
 *
 * <p>这个类不依赖数据库和 Spring 上下文（策略由缓存传入），因此可以纯单元测试。
 */
@Slf4j
@Service
public class PolicyEngine {

    private final PolicyCache policyCache;
    /** 时间窗条件按这个时区解释；可配置，跨时区部署时不用改代码 */
    private final ZoneId zone;

    public PolicyEngine(PolicyCache policyCache, AgentGuardProperties properties) {
        this.policyCache = policyCache;
        String zoneId = properties == null || properties.getPolicy().getZoneId() == null
                ? "Asia/Shanghai" : properties.getPolicy().getZoneId();
        this.zone = ZoneId.of(zoneId);
    }

    public DecisionResult evaluate(PolicyRequest request) {
        return evaluate(policyCache.enabledPolicies(), request);
    }

    /** 纯函数：给定策略集合与请求，返回判定结果 */
    public DecisionResult evaluate(List<Policy> policies, PolicyRequest request) {
        List<DecisionResult.PolicyMatch> matched = new ArrayList<>();
        List<Policy> denies = new ArrayList<>();
        List<Policy> allows = new ArrayList<>();
        Integer qpsLimit = null;

        for (Policy policy : policies) {
            if (!policy.isEnabled()) {
                continue;
            }
            if (!matchesSubject(policy, request)) {
                continue;
            }
            if (!matchesResource(policy.getResourcePattern(), request.resourceCode())) {
                continue;
            }
            if (!matchesAction(policy.getActions(), request.action())) {
                continue;
            }
            PolicyConditions conditions = parseConditions(policy.getConditionsJson());
            if (!matchesConditions(conditions, request)) {
                continue;
            }
            matched.add(new DecisionResult.PolicyMatch(policy.getId(), policy.getName(), policy.getEffect(),
                    policy.getPriority(), policy.getResourcePattern()));
            if (policy.getEffect() == PolicyEffect.DENY) {
                denies.add(policy);
            } else {
                allows.add(policy);
                if (conditions.maxQps() != null && conditions.maxQps() > 0) {
                    qpsLimit = qpsLimit == null ? conditions.maxQps() : Math.min(qpsLimit, conditions.maxQps());
                }
            }
        }

        if (!denies.isEmpty()) {
            return new DecisionResult(Decision.DENY, "命中禁止策略: " + joinNames(denies), matched, null);
        }
        if (!allows.isEmpty()) {
            return new DecisionResult(Decision.ALLOW, "命中允许策略: " + joinNames(allows), matched, qpsLimit);
        }
        return new DecisionResult(Decision.DENY, "默认拒绝：未命中任何允许策略（fail-closed）", matched, null);
    }

    private boolean matchesSubject(Policy policy, PolicyRequest request) {
        SubjectType type = policy.getSubjectType();
        if (type == null || type == SubjectType.ANY) {
            return true;
        }
        String value = policy.getSubjectValue();
        if (value == null || value.isBlank()) {
            return false;
        }
        if (type == SubjectType.AGENT) {
            return value.trim().equalsIgnoreCase(request.agentCode());
        }
        if (type == SubjectType.AGENT_TAG) {
            Set<String> tags = request.agentTags();
            return tags != null && tags.stream().anyMatch(tag -> tag.equalsIgnoreCase(value.trim()));
        }
        return false;
    }

    /**
     * 资源匹配：支持逗号分隔多模式，模式里可用 * 通配（如 crm.*、*.read、*）。
     */
    boolean matchesResource(String pattern, String resourceCode) {
        if (pattern == null || resourceCode == null) {
            return false;
        }
        for (String raw : pattern.split(",")) {
            String p = raw.trim();
            if (p.isEmpty()) {
                continue;
            }
            if ("*".equals(p)) {
                return true;
            }
            if (globMatches(p, resourceCode)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAction(String actions, String action) {
        if (actions == null || actions.isBlank()) {
            return "invoke".equals(action);
        }
        for (String raw : actions.split(",")) {
            String a = raw.trim();
            if ("*".equals(a) || a.equalsIgnoreCase(action)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesConditions(PolicyConditions conditions, PolicyRequest request) {
        if (conditions == null) {
            return true;
        }
        Instant at = request.at() == null ? Instant.now() : request.at();
        ZonedDateTime time = at.atZone(zone);

        if (conditions.daysOfWeek() != null && !conditions.daysOfWeek().isEmpty()
                && !conditions.daysOfWeek().contains(time.getDayOfWeek().getValue())) {
            return false;
        }
        if (conditions.startTime() != null && conditions.endTime() != null) {
            try {
                LocalTime start = LocalTime.parse(conditions.startTime().trim());
                LocalTime end = LocalTime.parse(conditions.endTime().trim());
                LocalTime now = time.toLocalTime();
                boolean inWindow = start.isBefore(end) || start.equals(end)
                        ? (!now.isBefore(start) && !now.isAfter(end))
                        : (!now.isBefore(start) || !now.isAfter(end));
                if (!inWindow) {
                    return false;
                }
            } catch (Exception e) {
                log.warn("策略时间窗格式非法，start={}, end={}", conditions.startTime(), conditions.endTime());
                return false;
            }
        }
        if (conditions.ipCidrs() != null && !conditions.ipCidrs().isEmpty()) {
            boolean anyMatch = conditions.ipCidrs().stream()
                    .anyMatch(cidr -> IpMatcher.matches(request.clientIp(), cidr));
            if (!anyMatch) {
                return false;
            }
        }
        return true;
    }

    public PolicyConditions parseConditions(String json) {
        if (json == null || json.isBlank()) {
            return PolicyConditions.empty();
        }
        try {
            return JsonUtils.fromJson(json, PolicyConditions.class);
        } catch (Exception e) {
            log.warn("策略条件 JSON 解析失败，按无条件处理: {}", json);
            return PolicyConditions.empty();
        }
    }

    private static boolean globMatches(String pattern, String value) {
        if (!pattern.contains("*")) {
            return pattern.equalsIgnoreCase(value);
        }
        String regex = Pattern.quote(pattern).replace("*", "\\E.*\\Q");
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(value).matches();
    }

    private static String joinNames(List<Policy> policies) {
        return policies.stream().map(Policy::getName).limit(3).reduce((a, b) -> a + " / " + b).orElse("");
    }
}
