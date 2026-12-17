package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.common.BizException;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.RiskEventVO;
import com.agentguard.domain.dto.RiskQuery;
import com.agentguard.domain.dto.RiskStatusRequest;
import com.agentguard.domain.enums.RiskEventStatus;
import com.agentguard.risk.RiskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

@Tag(name = "Risk", description = "风险事件")
@RestController
@RequestMapping("/api/admin/risk-events")
@RequiredArgsConstructor
public class RiskController {

    private final RiskService riskService;

    @Operation(summary = "分页查询风险事件")
    @GetMapping
    public ApiResponse<PageResult<RiskEventVO>> query(
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) String ruleCode,
            @RequestParam(required = false) RiskEventStatus status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(riskService.query(RiskQuery.of(agentId, ruleCode, status,
                parseInstant(from, "from"), parseInstant(to, "to"), page, size)));
    }

    @Operation(summary = "处置风险事件（确认 / 忽略）")
    @PatchMapping("/{id}/status")
    public ApiResponse<RiskEventVO> updateStatus(@PathVariable Long id, @Valid @RequestBody RiskStatusRequest request) {
        return ApiResponse.ok(riskService.updateStatus(id, request.status()));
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
