package com.agentguard.domain.dto;

import com.agentguard.domain.enums.AgentStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record AgentSaveRequest(
        @NotBlank(message = "Agent 编码不能为空")
        @Pattern(regexp = "^[a-zA-Z0-9._-]{3,64}$", message = "编码只能包含字母、数字、点、下划线、短横线，长度 3-64")
        String code,
        @NotBlank(message = "名称不能为空") String name,
        String description,
        String owner,
        String tags,
        @Min(value = 1, message = "QPS 上限至少为 1")
        @Max(value = 100000, message = "QPS 上限过大")
        Integer maxQps
) {
}
