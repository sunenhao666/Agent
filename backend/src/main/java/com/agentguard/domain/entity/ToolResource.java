package com.agentguard.domain.entity;

import com.agentguard.domain.enums.ResourceType;
import com.agentguard.domain.enums.RiskLevel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 受保护资源：Agent 能调用的工具 / 接口。网关按 code 找到它，再决定转发到哪里、是否脱敏。
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "tool_resource", indexes = {
        @Index(name = "uk_resource_code", columnList = "code", unique = true)
})
public class ToolResource extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 网关路径里的资源标识，如 crm.customer.read */
    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ResourceType type = ResourceType.HTTP_TOOL;

    @Column(length = 16)
    private String httpMethod = "POST";

    /** 上游真实地址，如 http://127.0.0.1:8080/demo/crm/customer */
    @Column(length = 512)
    private String upstreamUrl;

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private RiskLevel riskLevel = RiskLevel.LOW;

    /** 响应体是否做敏感信息（手机号/身份证/邮箱/银行卡）脱敏 */
    private boolean piiMasking = false;

    private int timeoutMs = 8000;

    /** 该资源的默认 QPS 上限 */
    private int maxQps = 100;

    /** 是否需要人工审批：命中后网关返回 202 + 审批单号，批准后凭单号重试才放行 */
    private boolean requireApproval = false;

    @Column(length = 256)
    private String tags;

    @Column(length = 512)
    private String description;

    /**
     * 该工具的入参 JSON Schema（可选）。
     *
     * <p>有它，MCP tools/list 与 LLM function calling 才能告诉模型"这个工具要传什么字段"；
     * 为空时退化成通用的 {@code {"payload": object}} 兜底 schema。
     */
    @Column(length = 2000)
    private String inputSchemaJson;

    private boolean enabled = true;
}
