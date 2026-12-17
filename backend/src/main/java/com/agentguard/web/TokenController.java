package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.domain.dto.IntrospectRequest;
import com.agentguard.domain.dto.IntrospectResponse;
import com.agentguard.domain.dto.TokenRequest;
import com.agentguard.domain.dto.TokenResponse;
import com.agentguard.service.TokenService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * OAuth2 风格令牌接口（client_credentials）。Agent 用 API Key 换取短期访问令牌。
 */
@Tag(name = "OAuth Token", description = "Agent 短期访问令牌")
@RestController
@RequestMapping("/api/oauth")
@RequiredArgsConstructor
public class TokenController {

    private final TokenService tokenService;

    @Operation(summary = "获取访问令牌", description = "grant_type=client_credentials，client_id=ak_xxx，client_secret=sk_xxx")
    @PostMapping("/token")
    public ApiResponse<TokenResponse> token(@Valid @RequestBody TokenRequest request) {
        return ApiResponse.ok(tokenService.issue(request));
    }

    @Operation(summary = "令牌自省")
    @PostMapping("/introspect")
    public ApiResponse<IntrospectResponse> introspect(@Valid @RequestBody IntrospectRequest request) {
        return ApiResponse.ok(tokenService.introspect(request.token()));
    }

    @Operation(summary = "吊销令牌")
    @PostMapping("/revoke")
    public ApiResponse<Void> revoke(@Valid @RequestBody IntrospectRequest request) {
        tokenService.revoke(request.token());
        return ApiResponse.ok();
    }
}
