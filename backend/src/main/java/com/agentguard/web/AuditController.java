package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.audit.AuditChainService;
import com.agentguard.common.BizException;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.AuditLogVO;
import com.agentguard.domain.dto.AuditQuery;
import com.agentguard.domain.dto.AuditStatsVO;
import com.agentguard.domain.enums.Decision;
import com.agentguard.service.AuditService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@Tag(name = "Audit", description = "调用审计日志")
@RestController
@RequestMapping("/api/admin/audit-logs")
@RequiredArgsConstructor
public class AuditController {

    private final AuditService auditService;

    @Operation(summary = "分页查询审计日志")
    @GetMapping
    public ApiResponse<PageResult<AuditLogVO>> query(
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) String resourceCode,
            @RequestParam(required = false) Decision decision,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(auditService.query(AuditQuery.of(agentId, resourceCode, decision, keyword,
                parseInstant(from, "from"), parseInstant(to, "to"), page, size)));
    }

    @Operation(summary = "审计统计")
    @GetMapping("/stats")
    public ApiResponse<AuditStatsVO> stats(@RequestParam(defaultValue = "24") int hours) {
        return ApiResponse.ok(auditService.stats(hours));
    }

    @Operation(summary = "校验审计哈希链（防篡改检查）",
            description = "按序号重算整条链的哈希，返回第一处断裂位置；正常应返回 valid=true")
    @GetMapping("/verify")
    public ApiResponse<AuditChainService.ChainVerifyResult> verify(@RequestParam(defaultValue = "1") int chainId) {
        return ApiResponse.ok(auditService.verify(chainId));
    }

    private static Instant parseInstant(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(value.trim());
        } catch (Exception e) {
            throw BizException.badRequest(name + " 需为 ISO-8601 时间，例如 2026-12-17T00:00:00Z");
        }
    }
}
