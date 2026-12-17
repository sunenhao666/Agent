package com.agentguard.web;

import com.agentguard.common.ApiResponse;
import com.agentguard.domain.dto.DashboardVO;
import com.agentguard.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Dashboard", description = "仪表盘")
@RestController
@RequestMapping("/api/admin/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @Operation(summary = "仪表盘总览")
    @GetMapping
    public ApiResponse<DashboardVO> overview(@RequestParam(defaultValue = "24") int hours) {
        return ApiResponse.ok(dashboardService.overview(hours));
    }
}
