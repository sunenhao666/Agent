package com.agentguard.config;

import com.agentguard.common.ApiResponse;
import com.agentguard.common.ErrorCode;
import com.agentguard.common.JsonUtils;
import com.agentguard.security.AdminJwtFilter;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Spring Security 配置。
 *
 * <p>只有 /api/admin/** 需要管理台令牌；网关 /gw/** 用自己的 Agent 鉴权链路（不走 Spring Security），
 * 前端静态资源与登录接口放行。
 *
 * <p>授权规则遵循"默认拒绝"：先显式列出放行入口，再对 /api/** 兜底 denyAll，
 * 这样新增一个接口如果忘了加规则，默认是 403 而不是"公开可访问"。
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private final AgentGuardProperties properties;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, AdminJwtFilter adminJwtFilter) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/admin/auth/login").permitAll()
                        // 登出只需要"已登录"，任何角色都可以吊销自己的令牌
                        .requestMatchers(HttpMethod.POST, "/api/admin/auth/logout").authenticated()
                        // RBAC：管理台的写操作一律要求 ADMIN，审计员（ROLE_AUDITOR）只读。
                        // 用 URL + 方法规则而不是逐个方法加注解，好处是集中可审计，
                        // 而且"新增一个写接口"默认就受保护，不会因为漏加注解而变成越权入口。
                        .requestMatchers(HttpMethod.POST, "/api/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/admin/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/**").authenticated()
                        // 网关自鉴权入口：认证由网关过滤器链 / TokenService 完成，不走 Spring Security
                        .requestMatchers("/gw/**", "/mcp", "/demo/**", "/api/oauth/**", "/api/agent/run").permitAll()
                        // 诊断面：供应商清单会暴露"平台接了哪些模型"，只给管理员
                        .requestMatchers("/api/agent/providers").hasRole("ADMIN")
                        // 调试面：H2 控制台能直接执行 SQL、Swagger/api-docs 会暴露全部接口结构，一律只给管理员
                        .requestMatchers("/h2-console/**", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
                        .hasRole("ADMIN")
                        // 监控面：Prometheus 只需要 health 与 prometheus 两个端点，保持免认证以便抓取；
                        // 其余 actuator 端点（metrics / env / configprops 等）会暴露内部拓扑与配置，只给管理员。
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/prometheus").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        // 兜底：/api 下没被显式列出的路径一律拒绝，避免"新接口忘了加规则就变成公开接口"
                        .requestMatchers("/api/**").denyAll()
                        // 其余是前端静态资源
                        .anyRequest().permitAll())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                writeJson(res, ErrorCode.UNAUTHORIZED.getHttpStatus(), "未登录或令牌已失效"))
                        .accessDeniedHandler((req, res, ex) ->
                                writeJson(res, ErrorCode.FORBIDDEN.getHttpStatus(), "权限不足")))
                .addFilterBefore(adminJwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        List<String> patterns = properties.getSecurity().getAllowedOriginPatterns();
        if (patterns == null || patterns.isEmpty()) {
            log.warn("agentguard.security.allowed-origin-patterns 为空，CORS 将拒绝所有跨域请求");
            patterns = List.of();
        } else if (patterns.contains("*")) {
            log.warn("CORS 允许任意来源（*），仅适合本地演示；生产请配置 agentguard.security.allowed-origin-patterns");
        }
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(patterns);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of(
                "X-Request-Id", "X-AgentGuard-Decision", "X-AgentGuard-Blocked-By",
                "X-AgentGuard-Approval-Id", "X-AgentGuard-Instance",
                "X-RateLimit-Limit", "X-RateLimit-Remaining"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private static void writeJson(HttpServletResponse response, int status, String message) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JsonUtils.toJson(ApiResponse.fail(
                status == 401 ? ErrorCode.UNAUTHORIZED : ErrorCode.FORBIDDEN, message)));
    }
}
