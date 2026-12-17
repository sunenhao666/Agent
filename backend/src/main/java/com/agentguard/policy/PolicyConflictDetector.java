package com.agentguard.policy;

import com.agentguard.domain.dto.PolicySaveRequest;
import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 策略冲突检测：找出"看起来会互相打架"的策略组合。
 *
 * <p>典型的坑：有人给某个 Agent 加了一条 ALLOW crm.*，而另一个人早就加了
 * DENY crm.customer.read。系统不会报错（Deny 优先），但那条 ALLOW 永远不会生效，
 * 排查起来非常痛苦。这里在保存前就把这种组合提示出来。
 *
 * <p>判定"冲突"的条件（全部满足）：
 * <ol>
 *     <li>主体范围可能重叠（ANY 与任何主体都重叠；同 Agent / 同标签必然重叠）；</li>
 *     <li>资源模式有交集（相等，或一方是另一方的前缀通配）；</li>
 *     <li>效果相反（一条 ALLOW 一条 DENY）。</li>
 * </ol>
 * 注意这是静态提示，不是错误：有些"冲突"是有意为之（例如先 ALLOW 再 DENY 兜底）。
 */
@Component
public class PolicyConflictDetector {

    public List<String> detect(PolicySaveRequest request, Long excludePolicyId, List<Policy> others) {
        List<String> warnings = new ArrayList<>();
        if (request.effect() == null || request.resourcePattern() == null) {
            return warnings;
        }
        for (Policy other : others) {
            if (excludePolicyId != null && excludePolicyId.equals(other.getId())) {
                continue;
            }
            if (!other.isEnabled()) {
                continue;
            }
            if (other.getEffect() == request.effect()) {
                continue;
            }
            if (!subjectsOverlap(request.subjectType(), request.subjectValue(),
                    other.getSubjectType(), other.getSubjectValue())) {
                continue;
            }
            String overlap = firstOverlap(request.resourcePattern(), other.getResourcePattern());
            if (overlap == null) {
                continue;
            }
            String advice = other.getEffect() == PolicyEffect.DENY
                    ? "DENY 优先，本条 ALLOW 在该资源上不会生效"
                    : "本条 DENY 会覆盖对方的 ALLOW";
            warnings.add("与策略「" + other.getName() + "」（" + other.getEffect()
                    + "，优先级 " + other.getPriority() + "）冲突：主体范围重叠，资源模式在「"
                    + overlap + "」上相交，" + advice);
        }
        return warnings;
    }

    static boolean subjectsOverlap(SubjectType t1, String v1, SubjectType t2, String v2) {
        if (t1 == SubjectType.ANY || t2 == SubjectType.ANY) {
            return true;
        }
        if (t1 == t2) {
            return v1 == null || v2 == null || v1.equalsIgnoreCase(v2);
        }
        // AGENT 与 AGENT_TAG：是否重叠取决于该 Agent 是否带这个标签，静态无法判定，按"可能重叠"提示
        return true;
    }

    /** 返回第一个相交的资源模式，没有交集返回 null */
    static String firstOverlap(String patternA, String patternB) {
        for (String a : split(patternA)) {
            for (String b : split(patternB)) {
                if (patternsIntersect(a, b)) {
                    return a.equals(b) ? a : a + " ↔ " + b;
                }
            }
        }
        return null;
    }

    private static boolean patternsIntersect(String a, String b) {
        if (a.equals(b) || "*".equals(a) || "*".equals(b)) {
            return true;
        }
        String prefixA = wildcardPrefix(a);
        String prefixB = wildcardPrefix(b);
        if (prefixA != null && prefixB != null) {
            return prefixA.startsWith(prefixB) || prefixB.startsWith(prefixA);
        }
        if (prefixA != null) {
            return b.startsWith(prefixA);
        }
        if (prefixB != null) {
            return a.startsWith(prefixB);
        }
        return false;
    }

    /** crm.* -> "crm."；order* -> "order"；普通模式返回 null */
    private static String wildcardPrefix(String pattern) {
        int star = pattern.indexOf('*');
        return star < 0 ? null : pattern.substring(0, star);
    }

    private static List<String> split(String patterns) {
        List<String> result = new ArrayList<>();
        if (patterns == null) {
            return result;
        }
        for (String p : patterns.split(",")) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }
}
