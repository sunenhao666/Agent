package com.agentguard.policy;

import java.time.Instant;
import java.util.Set;

/**
 * 策略判定输入。
 */
public record PolicyRequest(
        String agentCode,
        Set<String> agentTags,
        String resourceCode,
        String action,
        String clientIp,
        Instant at
) {
}
