package com.agentguard.security;

import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.entity.AdminUser;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * JWT 签发与校验。
 *
 * <p>两类令牌用 typ 声明区分，绝不能混用：
 * <ul>
 *     <li>admin：管理台登录令牌，可访问 /api/admin/**</li>
 *     <li>agent：Agent 短期访问令牌，只能走网关 /gw/**，且受策略与 scope 约束</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JwtService {

    public static final String TYPE_ADMIN = "admin";
    public static final String TYPE_AGENT = "agent";

    private final AgentGuardProperties properties;
    private final TokenBlacklist tokenBlacklist;

    private volatile SecretKey cachedKey;

    /**
     * 启动即校验签名密钥。
     *
     * <p>为什么必须做：yml 里为了"开箱能跑"给了一个内置演示密钥，
     * 如果生产部署忘了设 AGENTGUARD_JWT_SECRET，任何人都能用仓库里的公开密钥伪造管理台令牌。
     * 与其留一个"可能出事"的默认值，不如在持久化环境（mysql profile）直接拒绝启动。
     */
    @PostConstruct
    void verifySecret() {
        String secret = properties.getJwt().getSecret();
        boolean weak = secret == null || secret.isBlank()
                || AgentGuardProperties.Jwt.DEMO_DEFAULT_SECRET.equals(secret);
        if (!weak) {
            return;
        }
        if (properties.getJwt().isRequireExplicitSecret()) {
            throw new IllegalStateException("JWT 签名密钥仍是仓库内置的演示默认值，拒绝启动。"
                    + "请通过环境变量 AGENTGUARD_JWT_SECRET 设置一个足够随机的密钥"
                    + "（或在演示环境显式关闭 agentguard.jwt.require-explicit-secret）。");
        }
        log.warn("JWT 签名密钥使用仓库内置演示默认值，任何人都能伪造管理台令牌；"
                + "真实部署必须设置 AGENTGUARD_JWT_SECRET");
    }

    private SecretKey key() {
        SecretKey k = cachedKey;
        if (k == null) {
            synchronized (this) {
                if (cachedKey == null) {
                    // 对配置串做一次 SHA-256 派生，保证任何长度的配置都能得到合法的 256 位密钥
                    cachedKey = Keys.hmacShaKeyFor(sha256(properties.getJwt().getSecret()));
                }
                k = cachedKey;
            }
        }
        return k;
    }

    public String createAdminToken(AdminUser user) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(properties.getJwt().getAdminTokenTtlSeconds());
        return Jwts.builder()
                .subject(user.getUsername())
                .id(newJti())
                .claim("typ", TYPE_ADMIN)
                .claim("roles", splitCsv(user.getRoles()))
                .claim("displayName", user.getDisplayName())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key())
                .compact();
    }

    public String createAgentToken(Agent agent, Credential credential, List<String> scopes) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(properties.getJwt().getAgentTokenTtlSeconds());
        return Jwts.builder()
                .subject(agent.getCode())
                .id(newJti())
                .claim("typ", TYPE_AGENT)
                .claim("agentId", agent.getId())
                .claim("agentCode", agent.getCode())
                .claim("credentialId", credential.getId())
                .claim("keyId", credential.getKeyId())
                .claim("scopes", scopes)
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(key())
                .compact();
    }

    public Claims parse(String token) throws JwtException {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /** 校验管理台令牌（类型、签名、过期、黑名单），任何异常都视为未认证 */
    public Claims parseAdminToken(String token) {
        Claims claims = parse(token);
        if (!TYPE_ADMIN.equals(claims.get("typ", String.class))) {
            throw new JwtException("令牌类型不是管理台令牌");
        }
        if (tokenBlacklist.isRevoked(claims.getId())) {
            throw new JwtException("令牌已被吊销");
        }
        return claims;
    }

    /** 校验 Agent 令牌 */
    public Claims parseAgentToken(String token) {
        Claims claims = parse(token);
        if (!TYPE_AGENT.equals(claims.get("typ", String.class))) {
            throw new JwtException("令牌类型不是 Agent 令牌");
        }
        if (tokenBlacklist.isRevoked(claims.getId())) {
            throw new JwtException("令牌已被吊销");
        }
        return claims;
    }

    @SuppressWarnings("unchecked")
    public List<String> readStringList(Claims claims, String name) {
        Object raw = claims.get(name);
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        if (raw instanceof String s && !s.isBlank()) {
            return splitCsv(s);
        }
        return List.of();
    }

    public void revoke(Claims claims) {
        tokenBlacklist.revoke(claims.getId(), claims.getExpiration() == null ? null : claims.getExpiration().toInstant());
    }

    public long agentTokenTtlSeconds() {
        return properties.getJwt().getAgentTokenTtlSeconds();
    }

    public long adminTokenTtlSeconds() {
        return properties.getJwt().getAdminTokenTtlSeconds();
    }

    private static String newJti() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static byte[] sha256(String input) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
