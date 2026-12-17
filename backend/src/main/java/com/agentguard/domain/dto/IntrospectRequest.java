package com.agentguard.domain.dto;

import jakarta.validation.constraints.NotBlank;

public record IntrospectRequest(@NotBlank(message = "token 不能为空") String token) {
}
