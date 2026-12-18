package com.agentguard.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 有效 scope 计算：令牌 scope 与凭据当前 scope 的安全交集。
 *
 * <p>这组用例对应的真实缺陷：令牌里的 scope 只是签发时的快照，
 * 管理员收窄凭据权限后，旧令牌在 TTL 内仍带着旧权限（越权窗口）。
 */
class ScopeUtilsTest {

    @Test
    @DisplayName("parse：支持逗号/空格分隔，忽略空项")
    void parse() {
        assertThat(ScopeUtils.parse("weather.query, knowledge.search"))
                .containsExactly("weather.query", "knowledge.search");
        assertThat(ScopeUtils.parse("a b\tc")).containsExactly("a", "b", "c");
        assertThat(ScopeUtils.parse(null)).isEmpty();
        assertThat(ScopeUtils.parse("  ")).isEmpty();
    }

    @Test
    @DisplayName("权限收窄：令牌里的旧 scope 立即失效")
    void narrowedCredentialInvalidatesOldToken() {
        Set<String> effective = ScopeUtils.effective(
                List.of("weather.query", "knowledge.search", "crm.customer.read"),
                "weather.query,knowledge.search");
        assertThat(effective).containsExactlyInAnyOrder("weather.query", "knowledge.search");
        assertThat(effective).doesNotContain("crm.customer.read");
    }

    @Test
    @DisplayName("令牌申请了更窄的 scope：取交集，不会因为凭据更宽而提权")
    void tokenNarrowerThanCredential() {
        Set<String> effective = ScopeUtils.effective(List.of("weather.query"),
                "weather.query,knowledge.search,crm.customer.read");
        assertThat(effective).containsExactly("weather.query");
    }

    @Test
    @DisplayName("凭据是全量授权：令牌按需申请的窄 scope 生效")
    void credentialWildcard() {
        assertThat(ScopeUtils.effective(List.of("weather.query"), "*")).containsExactly("weather.query");
    }

    @Test
    @DisplayName("令牌是全量授权：权限上限由凭据当前范围决定")
    void tokenWildcard() {
        assertThat(ScopeUtils.effective(List.of("*"), "weather.query,knowledge.search"))
                .containsExactlyInAnyOrder("weather.query", "knowledge.search");
        assertThat(ScopeUtils.effective(List.of("*"), "*")).containsExactly("*");
    }

    @Test
    @DisplayName("完全不相交：有效 scope 为空（等价于拒绝所有资源）")
    void disjoint() {
        assertThat(ScopeUtils.effective(List.of("payment.refund"), "weather.query")).isEmpty();
    }
}
