package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.AgentSaveRequest;
import com.agentguard.domain.dto.AgentStatusRequest;
import com.agentguard.domain.dto.AgentVO;
import com.agentguard.domain.enums.AgentStatus;
import com.agentguard.service.AgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Agents", description = "Agent 管理")
@RestController
@RequestMapping("/api/admin/agents")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService agentService;

    @Operation(summary = "分页查询 Agent")
    @GetMapping
    public ApiResponse<PageResult<AgentVO>> query(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) AgentStatus status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(agentService.query(keyword, status, page, size));
    }

    @Operation(summary = "Agent 详情")
    @GetMapping("/{id}")
    public ApiResponse<AgentVO> get(@PathVariable Long id) {
        return ApiResponse.ok(agentService.get(id));
    }

    @Operation(summary = "创建 Agent")
    @PostMapping
    public ApiResponse<AgentVO> create(@Valid @RequestBody AgentSaveRequest request) {
        return ApiResponse.ok(agentService.create(request));
    }

    @Operation(summary = "更新 Agent")
    @PutMapping("/{id}")
    public ApiResponse<AgentVO> update(@PathVariable Long id, @Valid @RequestBody AgentSaveRequest request) {
        return ApiResponse.ok(agentService.update(id, request));
    }

    @Operation(summary = "启用 / 熔断 / 停用 Agent")
    @PatchMapping("/{id}/status")
    public ApiResponse<AgentVO> updateStatus(@PathVariable Long id, @Valid @RequestBody AgentStatusRequest request) {
        return ApiResponse.ok(agentService.updateStatus(id, request.status()));
    }

    @Operation(summary = "删除 Agent（需先删除其凭据）")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        agentService.delete(id);
        return ApiResponse.ok();
    }
}
