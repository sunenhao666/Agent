package com.agentguard.domain.entity;

import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.domain.enums.CredentialType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Agent 凭据（API Key）。
 *
 * <p>安全设计要点：
 * <ul>
 *     <li>keyId（ak_xxx）公开，用于定位凭据；secret（sk_xxx）只在创建/轮换时返回一次</li>
 *     <li>secret 不存明文，存 salt + SHA-256 哈希。这里不用 BCrypt：secret 本身是高熵随机串，
 *         不存在弱口令字典攻击风险，而网关是高频调用路径，需要校验足够快</li>
 *     <li>轮换时旧 secret 进入"宽限期"，到期自动失效，避免业务中断</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "agent_credential", indexes = {
        @Index(name = "uk_cred_key_id", columnList = "keyId", unique = true),
        @Index(name = "idx_cred_agent", columnList = "agentId")
})
public class Credential extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long agentId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private CredentialType type = CredentialType.API_KEY;

    @Column(nullable = false, unique = true, length = 64)
    private String keyId;

    @Column(nullable = false, length = 64)
    private String secretSalt;

    /** sha256(salt + ":" + secret) 的十六进制 */
    @Column(nullable = false, length = 128)
    private String secretHash;

    /** 仅用于界面展示，如 sk_live_ab12****xyz9 */
    @Column(length = 64)
    private String secretMasked;

    @Column(length = 64)
    private String previousSecretSalt;

    @Column(length = 128)
    private String previousSecretHash;

    /** 轮换宽限期截止时间，超过后旧 secret 失效 */
    private Instant previousExpireAt;

    /** 逗号分隔的授权范围（资源 code 或 *） */
    @Column(length = 512)
    private String scopes;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private CredentialStatus status = CredentialStatus.ACTIVE;

    private Instant expiresAt;

    private Instant lastUsedAt;

    @Column(length = 256)
    private String description;
}
