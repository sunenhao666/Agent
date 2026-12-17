package com.agentguard.domain.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * 管理台管理员账号。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "admin_user", indexes = {
        @Index(name = "uk_admin_username", columnList = "username", unique = true)
})
public class AdminUser extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    /** BCrypt 哈希，绝不存明文 */
    @Column(nullable = false, length = 200)
    private String passwordHash;

    @Column(length = 64)
    private String displayName;

    /** 逗号分隔的角色，如 ROLE_ADMIN,ROLE_AUDITOR */
    @Column(length = 200)
    private String roles;

    private boolean enabled = true;

    private Instant lastLoginAt;
}
