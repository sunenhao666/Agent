package com.agentguard.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 轮换凭据。graceSeconds 是旧 secret 的宽限期：0 表示旧 secret 立即失效。
 */
public record RotateRequest(
        @Min(0) @Max(86400) Integer graceSeconds
) {
    public int graceOrZero() {
        return graceSeconds == null ? 0 : graceSeconds;
    }
}
