package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.domain.dto.IntrospectResponse;
import com.agentguard.domain.dto.TokenRequest;
import com.agentguard.domain.dto.TokenResponse;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.enums.AgentStatus;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.CredentialRepository;
import com.agentguard.security.JwtService;
import com.agentguard.security.ScopeUtils;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 短期访问令牌服务（OAuth2 client_credentials 模式）。
 *
 * <p>为什么要"长期 API Key + 短期令牌"两层？
 * <ul>
 *     <li>API Key 是长期身份，存放在 Agent 侧，泄露风险相对集中，泄露后可轮换/吊销</li>
 *     <li>短期令牌（默认 5 分钟）即使被截获，攻击窗口也很小，且无需在服务端存会话</li>
 *     <li>令牌里带 scope，可以按需申请比凭据更窄的权限（最小权限原则）</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {

    private final CredentialService credentialService;
    private final AgentRepository agentRepository;
    private final CredentialRepository credentialRepository;
    private final JwtService jwtService;

    @Transactional
    public TokenResponse issue(TokenRequest request) {
        if (!"client_credentials".equals(request.grant_type())) {
            throw BizException.badRequest("仅支持 grant_type=client_credentials");
        }
        Credential credential = credentialService.authenticate(request.client_id(), request.client_secret())
                .orElseThrow(() -> BizException.unauthorized("client_id 或 client_secret 无效"));

        Agent agent = agentRepository.findById(credential.getAgentId())
                .orElseThrow(() -> BizException.unauthorized("Agent 不存在"));
        if (agent.getStatus() != AgentStatus.ACTIVE) {
            throw BizException.forbidden("Agent 状态为 " + agent.getStatus() + "，无法获取令牌");
        }

        Set<String> credentialScopes = new LinkedHashSet<>(splitScopes(credential.getScopes()));
        Set<String> requested = new LinkedHashSet<>(splitScopes(request.scope()));
        List<String> granted;
        if (requested.isEmpty()) {
            granted = List.copyOf(credentialScopes);
        } else {
            if (!credentialScopes.contains("*") && !credentialScopes.containsAll(requested)) {
                throw BizException.forbidden("申请的 scope 超出凭据授权范围: " + request.scope());
            }
            granted = List.copyOf(requested);
        }

        String token = jwtService.createAgentToken(agent, credential, granted);
        Claims claims = jwtService.parse(token);
        long ttl = jwtService.agentTokenTtlSeconds();
        log.info("为 Agent {} 签发访问令牌，scope={}", agent.getCode(), granted);
        return new TokenResponse(token, "Bearer", ttl, String.join(" ", granted), claims.getId(), granted);
    }

    /** 令牌自省：校验签名、类型、有效期、黑名单，并确认凭据仍然有效 */
    @Transactional(readOnly = true)
    public IntrospectResponse introspect(String token) {
        try {
            Claims claims = jwtService.parseAgentToken(token);
            String keyId = claims.get("keyId", String.class);
            Credential credential = keyId == null ? null : credentialRepository.findByKeyId(keyId).orElse(null);
            if (credential == null || credential.getStatus() != com.agentguard.domain.enums.CredentialStatus.ACTIVE) {
                return IntrospectResponse.inactive();
            }
            // 自省返回的是"当前真正生效"的 scope（令牌 scope ∩ 凭据当前 scope），
            // 与网关判定口径保持一致，避免调用方按令牌快照做决策而误判权限。
            List<String> effectiveScopes = List.copyOf(
                    ScopeUtils.effective(jwtService.readStringList(claims, "scopes"), credential.getScopes()));
            return new IntrospectResponse(true, "Bearer", claims.getId(),
                    claims.get("agentId", Long.class), claims.get("agentCode", String.class), keyId,
                    effectiveScopes,
                    claims.getIssuedAt() == null ? null : claims.getIssuedAt().toInstant(),
                    claims.getExpiration() == null ? null : claims.getExpiration().toInstant());
        } catch (Exception e) {
            return IntrospectResponse.inactive();
        }
    }

    public void revoke(String token) {
        try {
            Claims claims = jwtService.parseAgentToken(token);
            jwtService.revoke(claims);
            log.info("访问令牌已吊销，jti={}", claims.getId());
        } catch (Exception e) {
            throw BizException.badRequest("令牌无效或已过期");
        }
    }

    private static List<String> splitScopes(String scopes) {
        if (scopes == null || scopes.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(scopes.split("[,\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** 供网关判断凭据是否仍在有效期内时复用 */
    public boolean isCredentialUsable(Credential credential) {
        return credential != null
                && credential.getStatus() == com.agentguard.domain.enums.CredentialStatus.ACTIVE
                && (credential.getExpiresAt() == null || credential.getExpiresAt().isAfter(Instant.now()));
    }
}
