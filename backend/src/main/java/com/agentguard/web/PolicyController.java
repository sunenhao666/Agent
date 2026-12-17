package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.domain.dto.PolicyEvaluateRequest;
import com.agentguard.domain.dto.PolicyEvaluateResponse;
import com.agentguard.domain.dto.PolicySaveRequest;
import com.agentguard.domain.dto.PolicyVO;
import com.agentguard.domain.dto.PolicyVersionVO;
import com.agentguard.service.PolicyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "Policies", description = "授权策略管理")
@RestController
@RequestMapping("/api/admin/policies")
@RequiredArgsConstructor
public class PolicyController {

    private final PolicyService policyService;

    @Operation(summary = "策略列表（按优先级排序）")
    @GetMapping
    public ApiResponse<List<PolicyVO>> list() {
        return ApiResponse.ok(policyService.list());
    }

    @Operation(summary = "策略详情")
    @GetMapping("/{id}")
    public ApiResponse<PolicyVO> get(@PathVariable Long id) {
        return ApiResponse.ok(policyService.get(id));
    }

    @Operation(summary = "新增策略")
    @PostMapping
    public ApiResponse<PolicyVO> create(@Valid @RequestBody PolicySaveRequest request) {
        return ApiResponse.ok(policyService.create(request));
    }

    @Operation(summary = "更新策略")
    @PutMapping("/{id}")
    public ApiResponse<PolicyVO> update(@PathVariable Long id, @Valid @RequestBody PolicySaveRequest request) {
        return ApiResponse.ok(policyService.update(id, request));
    }

    @Operation(summary = "启用 / 停用策略")
    @PatchMapping("/{id}/enabled")
    public ApiResponse<PolicyVO> updateEnabled(@PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("enabled"));
        return ApiResponse.ok(policyService.updateEnabled(id, enabled));
    }

    @Operation(summary = "删除策略")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        policyService.delete(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "策略模拟（dry-run）", description = "不产生副作用，返回判定结果与命中的策略")
    @PostMapping("/evaluate")
    public ApiResponse<PolicyEvaluateResponse> evaluate(@Valid @RequestBody PolicyEvaluateRequest request) {
        return ApiResponse.ok(policyService.evaluate(request));
    }

    @Operation(summary = "冲突检测", description = "保存前调用，返回与现有策略可能冲突的提示（只提示不拦截）")
    @PostMapping("/conflicts")
    public ApiResponse<List<String>> conflicts(@Valid @RequestBody PolicySaveRequest request,
                                               @RequestParam(required = false) Long excludeId) {
        return ApiResponse.ok(policyService.checkConflicts(request, excludeId));
    }

    @Operation(summary = "策略版本历史")
    @GetMapping("/{id}/versions")
    public ApiResponse<List<PolicyVersionVO>> versions(@PathVariable Long id) {
        return ApiResponse.ok(policyService.versions(id));
    }

    @Operation(summary = "回滚到指定版本")
    @PostMapping("/{id}/rollback/{version}")
    public ApiResponse<PolicyVO> rollback(@PathVariable Long id, @PathVariable Integer version) {
        return ApiResponse.ok(policyService.rollback(id, version));
    }
}
