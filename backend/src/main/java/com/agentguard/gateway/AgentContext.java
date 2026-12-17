package com.agentguard.gateway;

import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.entity.ToolResource;
import com.agentguard.domain.enums.Decision;
import com.agentguard.domain.enums.RiskLevel;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一次网关调用的上下文：在过滤器链上传递的"请求 + 判定过程 + 响应"。
 *
 * <p>把整个处理过程显式建模成一个对象，好处是审计日志可以直接从它生成，
 * 每个过滤器只关心自己那一段，链路清晰、可测试。
 */
@Getter
@Setter
public class AgentContext {

    // ---------- 请求 ----------
    private String requestId;
    private String method;
    private String path;
    /** 去掉 /gw/{resourceCode} 之后的部分，转发给上游时拼在上游地址后面 */
    private String subPath;
    private String queryString;
    private String resourceCode;
    private ToolResource resource;
    private String clientIp;
    private Map<String, String> headers = new LinkedHashMap<>();
    private String body;
    private Instant startedAt = Instant.now();
    private long startNanos = System.nanoTime();

    // ---------- 身份 ----------
    private Agent agent;
    private Credential credential;
    private String keyId;
    private Set<String> scopes = new LinkedHashSet<>();
    /** API_KEY / BEARER */
    private String authType;

    // ---------- 判定 ----------
    private Decision decision = Decision.DENY;
    /** 拦截方：AUTH / POLICY / RATE_LIMIT / RISK / UPSTREAM / GATEWAY，为空表示正常放行 */
    private String blockedBy;
    private String denyReason;
    private List<Long> matchedPolicyIds = new ArrayList<>();
    private Integer qpsLimit;
    private Integer rateLimitRemaining;

    // ---------- 风控 ----------
    private RiskLevel riskLevel = RiskLevel.LOW;
    private List<String> riskRules = new ArrayList<>();

    // ---------- 响应 ----------
    private int responseStatus = 200;
    private String responseBody;
    private Map<String, String> responseHeaders = new LinkedHashMap<>();
    private long upstreamLatencyMs;

    public long elapsedMillis() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
