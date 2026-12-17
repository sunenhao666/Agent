package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.common.IdUtils;
import com.agentguard.domain.dto.CredentialCreateRequest;
import com.agentguard.domain.dto.CredentialCreatedVO;
import com.agentguard.domain.dto.CredentialVO;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.enums.CredentialStatus;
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
        return CredentialVO.from(credentialRepository.save(credential));
    }

    @Transactional
    public void delete(Long id) {
        credentialRepository.delete(load(id));
    }

    /**
     * 网关 / 令牌接口用：校验 keyId + secret，成功返回凭据。
     */
    @Transactional
    public Optional<Credential> authenticate(String keyId, String secret) {
        if (keyId == null || secret == null) {
            return Optional.empty();
        }
        Optional<Credential> optional = credentialRepository.findByKeyId(keyId);
        if (optional.isEmpty()) {
            return Optional.empty();
        }
        Credential credential = optional.get();
        Instant now = Instant.now();

        if (credential.getStatus() == CredentialStatus.ACTIVE
                && credential.getExpiresAt() != null && credential.getExpiresAt().isBefore(now)) {
            credential.setStatus(CredentialStatus.EXPIRED);
            credentialRepository.save(credential);
            return Optional.empty();
        }
        if (credential.getStatus() != CredentialStatus.ACTIVE) {
            return Optional.empty();
        }
        if (!matches(credential, secret, now)) {
            return Optional.empty();
        }
        // lastUsedAt 只做"分钟级"更新，避免每个请求都写库
        if (credential.getLastUsedAt() == null || credential.getLastUsedAt().plusSeconds(60).isBefore(now)) {
            credential.setLastUsedAt(now);
            credentialRepository.save(credential);
        }
        return Optional.of(credential);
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
