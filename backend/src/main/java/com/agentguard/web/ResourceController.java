package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.ResourceSaveRequest;
import com.agentguard.domain.dto.ResourceVO;
import com.agentguard.domain.enums.ResourceType;
import com.agentguard.domain.enums.RiskLevel;
import com.agentguard.service.ResourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Resources", description = "受保护资源（工具/接口）注册")
@RestController
@RequestMapping("/api/admin/resources")
@RequiredArgsConstructor
public class ResourceController {

    private final ResourceService resourceService;

    @Operation(summary = "分页查询资源")
    @GetMapping
    public ApiResponse<PageResult<ResourceVO>> query(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) ResourceType type,
            @RequestParam(required = false) RiskLevel riskLevel,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(resourceService.query(keyword, type, riskLevel, page, size));
    }

    @Operation(summary = "全部资源（下拉选择用）")
    @GetMapping("/all")
    public ApiResponse<List<ResourceVO>> listAll() {
        return ApiResponse.ok(resourceService.listAll());
    }

    @Operation(summary = "注册资源")
    @PostMapping
    public ApiResponse<ResourceVO> create(@Valid @RequestBody ResourceSaveRequest request) {
        return ApiResponse.ok(resourceService.create(request));
    }

    @Operation(summary = "更新资源")
    @PutMapping("/{id}")
    public ApiResponse<ResourceVO> update(@PathVariable Long id, @Valid @RequestBody ResourceSaveRequest request) {
        return ApiResponse.ok(resourceService.update(id, request));
    }

    @Operation(summary = "删除资源")
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        resourceService.delete(id);
        return ApiResponse.ok();
    }
}
