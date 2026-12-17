package com.agentguard.domain.dto;

import com.agentguard.domain.enums.RiskEventStatus;
import jakarta.validation.constraints.NotNull;

public record RiskStatusRequest(@NotNull(message = "状态不能为空") RiskEventStatus status) {
}
