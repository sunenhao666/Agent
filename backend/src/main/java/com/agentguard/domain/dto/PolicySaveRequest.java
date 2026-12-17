package com.agentguard.domain.dto;

import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record PolicySaveRequest(
        @NotBlank(message = "策略名称不能为空") String name,
        String description,
        Integer priority,
        @NotNull(message = "效果不能为空") PolicyEffect effect,
        @NotNull(message = "主体类型不能为空") SubjectType subjectType,
        String subjectValue,
        @NotBlank(message = "资源模式不能为空") String resourcePattern,
        String actions,
        /** JSON 字符串，结构见 PolicyConditions；为空表示无条件 */
        String conditionsJson,
        Boolean enabled
) {
}
