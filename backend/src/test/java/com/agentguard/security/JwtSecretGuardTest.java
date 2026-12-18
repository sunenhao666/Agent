package com.agentguard.security;

import com.agentguard.config.AgentGuardProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * JWT 签名密钥守卫：内置演示密钥不能默默带进真实部署。
 *
 * <p>yml 里为了"开箱能跑"给了一个公开的默认密钥。如果生产忘了设 AGENTGUARD_JWT_SECRET，
 * 任何人都能用仓库里的密钥伪造管理台令牌 —— 所以持久化环境（mysql profile）直接拒绝启动。
 */
class JwtSecretGuardTest {

    private static final TokenBlacklist NOOP_BLACKLIST = new TokenBlacklist() {
        @Override
        public void revoke(String jti, Instant expiresAt) {
        }

        @Override
        public boolean isRevoked(String jti) {
            return false;
        }
    };

    private static JwtService service(String secret, boolean requireExplicit) {
        AgentGuardProperties properties = new AgentGuardProperties();
        properties.getJwt().setSecret(secret);
        properties.getJwt().setRequireExplicitSecret(requireExplicit);
        return new JwtService(properties, NOOP_BLACKLIST);
    }

    @Test
    @DisplayName("演示环境（require-explicit-secret=false）：默认密钥只告警，不影响启动")
    void demoSecretOnlyWarns() {
        JwtService jwtService = service(AgentGuardProperties.Jwt.DEMO_DEFAULT_SECRET, false);

        assertThat(jwtService.adminTokenTtlSeconds()).isEqualTo(86400);
    }

    @Test
    @DisplayName("持久化环境（require-explicit-secret=true）：仍是默认密钥就拒绝启动")
    void demoSecretFailsFast() {
        JwtService jwtService = service(AgentGuardProperties.Jwt.DEMO_DEFAULT_SECRET, true);

        assertThatThrownBy(jwtService::verifySecret)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("AGENTGUARD_JWT_SECRET");
    }

    @Test
    @DisplayName("空密钥同样视为不安全")
    void blankSecretFailsFast() {
        JwtService jwtService = service("  ", true);

        assertThatThrownBy(jwtService::verifySecret)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("自定义密钥可以正常启动并签发令牌")
    void customSecretWorks() {
        JwtService jwtService = service("a-random-secret-that-is-long-enough-for-demo", true);
        jwtService.verifySecret();

        assertThat(jwtService.agentTokenTtlSeconds()).isEqualTo(300);
    }
}
