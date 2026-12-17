package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.ApprovalVO;
import com.agentguard.domain.enums.ApprovalStatus;
import com.agentguard.service.ApprovalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "Approvals", description = "高危操作人工审批")
@RestController
@RequestMapping("/api/admin/approvals")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalService approvalService;

    @Operation(summary = "分页查询审批单")
    @GetMapping
    public ApiResponse<PageResult<ApprovalVO>> query(
            @RequestParam(required = false) ApprovalStatus status,
            @RequestParam(required = false) Long agentId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(approvalService.query(status, agentId, page, size));
    }

    @Operation(summary = "批准审批单")
    @PostMapping("/{ticketNo}/approve")
    public ApiResponse<ApprovalVO> approve(@PathVariable String ticketNo,
                                           @RequestBody(required = false) Map<String, String> body) {
        return ApiResponse.ok(approvalService.approve(ticketNo, currentUser(),
                body == null ? null : body.get("comment")));
    }

    @Operation(summary = "拒绝审批单")
    @PostMapping("/{ticketNo}/reject")
    public ApiResponse<ApprovalVO> reject(@PathVariable String ticketNo,
                                          @RequestBody(required = false) Map<String, String> body) {
        return ApiResponse.ok(approvalService.reject(ticketNo, currentUser(),
                body == null ? null : body.get("comment")));
    }

    private static String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || authentication.getName() == null ? "unknown" : authentication.getName();
    }
}
