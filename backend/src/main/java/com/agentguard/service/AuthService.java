package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.domain.dto.LoginRequest;
import com.agentguard.domain.dto.LoginResponse;
import com.agentguard.domain.entity.AdminUser;
import com.agentguard.repository.AdminUserRepository;
import com.agentguard.security.JwtService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * 管理台登录。
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AdminUserRepository adminUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional
    public LoginResponse login(LoginRequest request) {
        AdminUser user = adminUserRepository.findByUsername(request.username())
                .orElseThrow(() -> BizException.unauthorized("用户名或密码错误"));
        if (!user.isEnabled()) {
            throw BizException.forbidden("账号已被禁用");
        }
        // 统一提示"用户名或密码错误"，不区分账号是否存在，避免账号枚举
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw BizException.unauthorized("用户名或密码错误");
        }
        user.setLastLoginAt(Instant.now());
        adminUserRepository.save(user);

        String token = jwtService.createAdminToken(user);
        return new LoginResponse(token, "Bearer", jwtService.adminTokenTtlSeconds(), toVO(user));
    }

    @Transactional(readOnly = true)
    public LoginResponse.AdminUserVO currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw BizException.unauthorized("未登录");
        }
        AdminUser user = adminUserRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> BizException.unauthorized("用户不存在"));
        return toVO(user);
    }

    /** 退出登录：把当前令牌的 jti 加入黑名单，令牌立即失效（无状态 JWT 的标准吊销做法） */
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            Claims claims = jwtService.parseAdminToken(token);
            jwtService.revoke(claims);
        } catch (Exception ignored) {
            // 令牌本来就无效，无需处理
        }
    }

    private static LoginResponse.AdminUserVO toVO(AdminUser user) {
        List<String> roles = user.getRoles() == null ? List.of()
                : Arrays.stream(user.getRoles().split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return new LoginResponse.AdminUserVO(user.getId(), user.getUsername(), user.getDisplayName(), roles);
    }
}
