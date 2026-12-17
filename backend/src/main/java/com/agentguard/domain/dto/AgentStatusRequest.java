package com.agentguard.domain.dto;

import com.agentguard.domain.enums.AgentStatus;
import jakarta.validation.constraints.NotNull;

public record AgentStatusRequest(@NotNull(message = "状态不能为空") AgentStatus status) {
}
