package com.agentguard.gateway.filter;

import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.enums.AgentStatus;
import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.gateway.GatewayLookupCache;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.CredentialRepository;
import com.agentguard.security.JwtService;
import com.agentguard.security.ScopeUtils;
import com.agentguard.service.CredentialService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

/**
 * 认证过滤器：确定"你是谁"。
 *
 * <p>支持两种身份证明：
 * <ul>
 *     <li>长期 API Key：<code>X-Agent-Key: ak_xxx:sk_xxx</code>（或 X-API-Key + X-API-Secret）</li>
 *     <li>短期令牌：<code>Authorization: Bearer &lt;jwt&gt;</code>（由 /api/oauth/token 签发）</li>
 * </ul>
 *
 * <p>认证通过后还要做两件事：Agent 必须处于 ACTIVE 状态（被熔断的直接拒绝）、
 * 凭据的 scope 必须覆盖被调用的资源。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthenticateFilter implements GatewayFilter {

    private final CredentialService credentialService;
    private final CredentialRepository credentialRepository;
    private final AgentRepository agentRepository;
    private final JwtService jwtService;
    private final GatewayLookupCache lookupCache;
    private final com.agentguard.risk.RiskService riskService;

    @Override
    public int getOrder() {
        return 10;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        // 1) 短期令牌
        String authorization = ctx.getHeaders().get("authorization");
        if (authorization != null && authorization.startsWith("Bearer ")) {
            return authenticateBearer(ctx, authorization.substring(7).trim());
        }
        // 2) 长期 API Key
        String agentKey = ctx.getHeaders().get("x-agent-key");
        if (agentKey != null && agentKey.contains(":")) {
            String[] parts = agentKey.split(":", 2);
            return authenticateApiKey(ctx, parts[0].trim(), parts[1].trim());
        }
        String keyId = ctx.getHeaders().get("x-api-key");
        String secret = ctx.getHeaders().get("x-api-secret");
        if (keyId != null && secret != null) {
            return authenticateApiKey(ctx, keyId.trim(), secret.trim());
        }
        return reject(ctx, 401, "缺少身份凭据：请提供 X-Agent-Key（ak:sk）或 Authorization: Bearer <token>");
    }

    private FilterResult authenticateApiKey(AgentContext ctx, String keyId, String secret) {
        Optional<Credential> credential = credentialService.authenticate(keyId, secret);
        if (credential.isEmpty()) {
            return reject(ctx, 401, "API Key 无效、已吊销或已过期");
        }
        Credential cred = credential.get();
        Agent agent = lookupCache.getAgent(cred.getAgentId(),
                id -> agentRepository.findById(id).orElse(null));
        if (agent == null) {
            return reject(ctx, 401, "凭据关联的 Agent 不存在");
        }
        ctx.setAuthType("API_KEY");
        ctx.setCredential(cred);
        ctx.setKeyId(cred.getKeyId());
        ctx.setScopes(new LinkedHashSet<>(splitCsv(cred.getScopes())));
        return checkAgentAndScope(ctx, agent);
    }

    private FilterResult authenticateBearer(AgentContext ctx, String token) {
        Claims claims;
        try {
            claims = jwtService.parseAgentToken(token);
        } catch (Exception e) {
            return reject(ctx, 401, "访问令牌无效、已过期或已被吊销");
        }
        String keyId = claims.get("keyId", String.class);
        Long agentId = claims.get("agentId", Long.class);
        Credential cred = keyId == null ? null : lookupCache.getCredential(keyId,
                k -> credentialRepository.findByKeyId(k).orElse(null));
        if (cred == null || cred.getStatus() != CredentialStatus.ACTIVE
                || (cred.getExpiresAt() != null && cred.getExpiresAt().isBefore(Instant.now()))) {
            return reject(ctx, 401, "令牌对应的凭据已失效");
        }
        // 交叉校验：令牌声明的 Agent 必须就是这张凭据归属的 Agent，
        // 防止"凭据被改绑 / 令牌与凭据错配"时用 A 的令牌驱动 B 的身份。
        if (agentId == null || !agentId.equals(cred.getAgentId())) {
            log.warn("令牌与凭据归属不一致: token.agentId={}, credential.agentId={}", agentId, cred.getAgentId());
            return reject(ctx, 401, "令牌与凭据归属不一致，请重新申请令牌");
        }
        Agent agent = lookupCache.getAgent(agentId, id -> agentRepository.findById(id).orElse(null));
        if (agent == null) {
            return reject(ctx, 401, "令牌关联的 Agent 不存在");
        }
        ctx.setAuthType("BEARER");
        ctx.setCredential(cred);
        ctx.setKeyId(keyId);
        // 关键：有效 scope = 令牌 scope ∩ 凭据当前 scope。
        // 令牌里的 scope 只是签发时的快照，管理员收窄凭据权限后，旧令牌必须立刻失去这部分权限。
        Set<String> effective = ScopeUtils.effective(jwtService.readStringList(claims, "scopes"), cred.getScopes());
        ctx.setScopes(new LinkedHashSet<>(effective));
        return checkAgentAndScope(ctx, agent);
    }

    private FilterResult checkAgentAndScope(AgentContext ctx, Agent agent) {
        if (agent.getStatus() != AgentStatus.ACTIVE) {
            ctx.setAgent(agent);
            ctx.setBlockedBy("AUTH");
            return FilterResult.reject(403, "Agent 状态为 " + agent.getStatus() + "（可能已被熔断），禁止调用");
        }
        ctx.setAgent(agent);
        Set<String> scopes = ctx.getScopes();
        String code = ctx.getResourceCode();
        boolean scopeOk = scopes.contains("*")
                || scopes.contains(code)
                || scopes.contains("resource:" + code);
        if (!scopeOk) {
            ctx.setBlockedBy("AUTH");
            // scope 越权是"越权尝试"最典型的形态，必须和策略层拒绝一样计入熔断计数，
            // 否则一个 Agent 可以无限次试探自己权限外的资源而不受任何惩罚。
            riskService.onUnauthorizedAttempt(agent.getId(), agent.getName(), code, ctx.getRequestId(),
                    "凭据授权范围不包含该资源（当前 scope: " + scopes + "）");
            return FilterResult.reject(403, "凭据授权范围不包含资源 " + code + "（当前 scope: " + scopes + "）");
        }
        return FilterResult.continueChain();
    }

    private FilterResult reject(AgentContext ctx, int status, String reason) {
        ctx.setBlockedBy("AUTH");
        log.debug("网关认证失败: {}", reason);
        return FilterResult.reject(status, reason);
    }

    private static java.util.List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return java.util.List.of();
        }
        return java.util.Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
