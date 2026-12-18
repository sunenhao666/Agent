package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.common.IdUtils;
import com.agentguard.domain.dto.CredentialCreateRequest;
import com.agentguard.domain.dto.CredentialCreatedVO;
import com.agentguard.domain.dto.CredentialVO;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.gateway.GatewayLookupCache;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.CredentialRepository;
import com.agentguard.security.SecretHasher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 凭据（API Key）管理：签发、轮换、吊销、校验。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CredentialService {

    private final CredentialRepository credentialRepository;
    private final AgentRepository agentRepository;
    private final SecretHasher secretHasher;
    private final GatewayLookupCache lookupCache;

    @Transactional(readOnly = true)
    public List<CredentialVO> listByAgent(Long agentId) {
        return credentialRepository.findByAgentIdOrderByCreatedAtDesc(agentId).stream()
                .map(CredentialVO::from)
                .toList();
    }

    /** 签发新凭据。secret 只在返回值里出现一次，数据库只存哈希。 */
    @Transactional
    public CredentialCreatedVO create(Long agentId, CredentialCreateRequest request) {
        Agent agent = agentRepository.findById(agentId)
                .orElseThrow(() -> BizException.notFound("Agent 不存在: " + agentId));

        String keyId = "ak_" + IdUtils.randomString(20);
        String secret = "sk_" + IdUtils.randomString(40);
        String salt = IdUtils.randomSalt(16);

        Credential credential = new Credential();
        credential.setAgentId(agent.getId());
        credential.setKeyId(keyId);
        credential.setSecretSalt(salt);
        credential.setSecretHash(secretHasher.hash(salt, secret));
        credential.setSecretMasked(secretHasher.mask(secret));
        credential.setScopes(normalizeScopes(request.scopes()));
        credential.setStatus(CredentialStatus.ACTIVE);
        credential.setDescription(request.description());
        if (request.expiresInDays() != null && request.expiresInDays() > 0) {
            credential.setExpiresAt(Instant.now().plus(Duration.ofDays(request.expiresInDays())));
        }
        credential = credentialRepository.save(credential);

        log.info("为 Agent {} 签发凭据 {}", agent.getCode(), keyId);
        return new CredentialCreatedVO(credential.getId(), agentId, keyId, secret, credential.getSecretMasked(),
                CredentialVO.splitScopes(credential.getScopes()), credential.getExpiresAt(), null,
                "secret 仅此一次可见，请立即复制保存；平台只保存其哈希，无法再次查看。");
    }

    /**
     * 轮换凭据：生成新 secret；旧 secret 在宽限期内仍然可用，避免业务瞬断。
     */
    @Transactional
    public CredentialCreatedVO rotate(Long id, int graceSeconds) {
        Credential credential = load(id);
        if (credential.getStatus() != CredentialStatus.ACTIVE) {
            throw BizException.conflict("只有生效中的凭据可以轮换");
        }
        String secret = "sk_" + IdUtils.randomString(40);
        String salt = IdUtils.randomSalt(16);

        if (graceSeconds > 0) {
            credential.setPreviousSecretSalt(credential.getSecretSalt());
            credential.setPreviousSecretHash(credential.getSecretHash());
            credential.setPreviousExpireAt(Instant.now().plusSeconds(graceSeconds));
        } else {
            credential.setPreviousSecretSalt(null);
            credential.setPreviousSecretHash(null);
            credential.setPreviousExpireAt(null);
        }
        credential.setSecretSalt(salt);
        credential.setSecretHash(secretHasher.hash(salt, secret));
        credential.setSecretMasked(secretHasher.mask(secret));
        credential = credentialRepository.save(credential);
        lookupCache.evictCredential(credential.getKeyId());

        log.info("凭据 {} 已轮换，宽限期 {} 秒", credential.getKeyId(), graceSeconds);
        return new CredentialCreatedVO(credential.getId(), credential.getAgentId(), credential.getKeyId(), secret,
                credential.getSecretMasked(), CredentialVO.splitScopes(credential.getScopes()),
                credential.getExpiresAt(), credential.getPreviousExpireAt(),
                graceSeconds > 0
                        ? "旧 secret 将在 " + graceSeconds + " 秒后失效，请尽快替换。"
                        : "旧 secret 已立即失效。");
    }

    @Transactional
    public CredentialVO revoke(Long id) {
        Credential credential = load(id);
        credential.setStatus(CredentialStatus.REVOKED);
        credential.setPreviousSecretSalt(null);
        credential.setPreviousSecretHash(null);
        credential.setPreviousExpireAt(null);
        log.info("凭据 {} 已吊销", credential.getKeyId());
        lookupCache.evictCredential(credential.getKeyId());
        return CredentialVO.from(credentialRepository.save(credential));
    }

    @Transactional
    public void delete(Long id) {
        Credential credential = load(id);
        lookupCache.evictCredential(credential.getKeyId());
        credentialRepository.delete(credential);
    }

    /**
     * 网关 / 令牌接口用：校验 keyId + secret，成功返回凭据。
     *
     * <p>热路径先走本地缓存（Caffeine，短 TTL）；只有缓存未命中或校验失败才回源数据库。
     * 校验失败要回源一次，是因为缓存可能陈旧（刚刚被吊销/轮换），不能因为旧快照误拒合法请求。
     */
    @Transactional
    public Optional<Credential> authenticate(String keyId, String secret) {
        if (keyId == null || secret == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();

        Credential credential = lookupCache.getCredential(keyId,
                k -> credentialRepository.findByKeyId(k).orElse(null));
        if (credential == null) {
            return Optional.empty();
        }
        if (!validate(credential, secret, now)) {
            // 可能是缓存陈旧，回源再确认一次
            Credential fresh = credentialRepository.findByKeyId(keyId).orElse(null);
            if (fresh == null) {
                lookupCache.evictCredential(keyId);
                return Optional.empty();
            }
            if (!validate(fresh, secret, now)) {
                markExpiredIfNeeded(fresh, now);
                return Optional.empty();
            }
            credential = fresh;
            // 回源成功说明本地缓存已经过期（例如其他节点刚轮换过 secret）：
            // 必须让缓存失效，否则在 TTL 到期前每个请求都会"缓存不匹配 → 回源查库"，
            // 等于把热路径缓存变成了每请求一次数据库查询。
            lookupCache.evictCredential(keyId);
        }

        // lastUsedAt 只做"分钟级"更新，避免每个请求都写库
        if (credential.getLastUsedAt() == null || credential.getLastUsedAt().plusSeconds(60).isBefore(now)) {
            Credential persisted = credentialRepository.findByKeyId(keyId).orElse(null);
            if (persisted != null) {
                persisted.setLastUsedAt(now);
                credentialRepository.save(persisted);
                // 写库后让缓存失效，下一次请求拿到带最新 lastUsedAt 的快照
                lookupCache.evictCredential(keyId);
            }
        }
        return Optional.of(credential);
    }

    /**
     * 纯校验：状态、有效期、secret 是否匹配（含轮换宽限期内的旧 secret）。
     * 不做任何数据库写入，便于复用在缓存路径和令牌签发路径上。
     */
    public boolean validate(Credential credential, String secret, Instant now) {
        if (credential == null || secret == null) {
            return false;
        }
        if (credential.getStatus() != CredentialStatus.ACTIVE) {
            return false;
        }
        if (credential.getExpiresAt() != null && credential.getExpiresAt().isBefore(now)) {
            return false;
        }
        return matches(credential, secret, now);
    }

    private void markExpiredIfNeeded(Credential credential, Instant now) {
        if (credential.getStatus() == CredentialStatus.ACTIVE
                && credential.getExpiresAt() != null && credential.getExpiresAt().isBefore(now)) {
            credential.setStatus(CredentialStatus.EXPIRED);
            credentialRepository.save(credential);
            lookupCache.evictCredential(credential.getKeyId());
        }
    }

    private boolean matches(Credential credential, String secret, Instant now) {
        if (secretHasher.matches(credential.getSecretSalt(), secret, credential.getSecretHash())) {
            return true;
        }
        // 轮换宽限期内的旧 secret
        return credential.getPreviousSecretHash() != null
                && credential.getPreviousExpireAt() != null
                && credential.getPreviousExpireAt().isAfter(now)
                && secretHasher.matches(credential.getPreviousSecretSalt(), secret, credential.getPreviousSecretHash());
    }

    @Transactional(readOnly = true)
    public Credential load(Long id) {
        return credentialRepository.findById(id).orElseThrow(() -> BizException.notFound("凭据不存在: " + id));
    }

    @Transactional(readOnly = true)
    public long countActive() {
        return credentialRepository.findAll().stream()
                .filter(c -> c.getStatus() == CredentialStatus.ACTIVE)
                .count();
    }

    private static String normalizeScopes(String scopes) {
        return String.join(",", CredentialVO.splitScopes(scopes));
    }
}
