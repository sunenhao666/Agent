package com.agentguard.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * scope 解析与"有效权限"计算。
 *
 * <p>为什么需要它：短期令牌（JWT）里的 scope 是<b>签发那一刻</b>的快照。
 * 如果管理员随后把凭据的授权范围收窄，旧令牌在 TTL（默认 5 分钟）内仍然带着旧权限，
 * 这就是一个真实的越权窗口。
 *
 * <p>因此网关判定时不能只看令牌，而要以<b>凭据当前 scope</b> 为准：
 * <ul>
 *     <li>令牌是全量（*）授权 → 有效 scope = 凭据当前 scope</li>
 *     <li>凭据是全量（*）授权 → 有效 scope = 令牌申请的（可能更窄的）scope</li>
 *     <li>两者都是具体列表 → 取交集</li>
 * </ul>
 * 结果：权限收窄立即生效（受凭据缓存 TTL 影响，最长 5 秒）；权限放宽需要重新申请令牌，符合最小权限原则。
 */
public final class ScopeUtils {

    private ScopeUtils() {
    }

    /** 解析逗号/空格分隔的 scope 字符串 */
    public static Set<String> parse(String scopes) {
        Set<String> result = new LinkedHashSet<>();
        if (scopes == null || scopes.isBlank()) {
            return result;
        }
        for (String item : scopes.split("[,\\s]+")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    /**
     * 计算有效 scope：令牌 scope 与凭据当前 scope 的"安全交集"。
     *
     * @param tokenScopes      令牌里携带的 scope
     * @param credentialScopes 凭据当前的 scope（数据库里的真值）
     */
    public static Set<String> effective(Collection<String> tokenScopes, String credentialScopes) {
        Set<String> current = parse(credentialScopes);
        Set<String> token = tokenScopes == null ? Set.of() : new LinkedHashSet<>(tokenScopes);
        if (token.contains("*")) {
            // 令牌是全量授权：权限上限完全由凭据当前范围决定
            return current;
        }
        if (current.contains("*")) {
            // 凭据是全量授权：令牌可以按需申请更窄的范围
            return token;
        }
        Set<String> result = new LinkedHashSet<>(token);
        result.retainAll(current);
        return result;
    }
}
