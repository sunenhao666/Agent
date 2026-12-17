package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.domain.dto.CredentialCreateRequest;
import com.agentguard.domain.dto.CredentialCreatedVO;
import com.agentguard.domain.dto.CredentialVO;
import com.agentguard.domain.dto.RotateRequest;
import com.agentguard.service.CredentialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Credentials", description = "Agent 凭据（API Key）管理")
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class CredentialController {

    private final CredentialService credentialService;

    @Operation(summary = "查询某个 Agent 的全部凭据")
    @GetMapping("/agents/{agentId}/credentials")
    public ApiResponse<List<CredentialVO>> list(@PathVariable Long agentId) {
        return ApiResponse.ok(credentialService.listByAgent(agentId));
    }

    @Operation(summary = "签发新凭据（secret 只返回一次）")
    @PostMapping("/agents/{agentId}/credentials")
    public ApiResponse<CredentialCreatedVO> create(@PathVariable Long agentId,
                                                   @Valid @RequestBody CredentialCreateRequest request) {
        return ApiResponse.ok(credentialService.create(agentId, request));
    }

    @Operation(summary = "轮换凭据（graceSeconds 为旧 secret 的宽限期）")
    @PostMapping("/credentials/{id}/rotate")
    public ApiResponse<CredentialCreatedVO> rotate(@PathVariable Long id,
                                                   @Valid @RequestBody(required = false) RotateRequest request) {
        int grace = request == null ? 0 : request.graceOrZero();
        return ApiResponse.ok(credentialService.rotate(id, grace));
    }

    @Operation(summary = "吊销凭据（立即失效）")
    @PostMapping("/credentials/{id}/revoke")
    public ApiResponse<CredentialVO> revoke(@PathVariable Long id) {
        return ApiResponse.ok(credentialService.revoke(id));
    }

    @Operation(summary = "删除凭据")
    @DeleteMapping("/credentials/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        credentialService.delete(id);
        return ApiResponse.ok();
    }
}
