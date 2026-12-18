package com.agentguard.risk;

import com.agentguard.common.BizException;
import com.agentguard.common.PageResult;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.RiskEventVO;
import com.agentguard.domain.dto.RiskQuery;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.RiskEvent;
import com.agentguard.domain.enums.AgentStatus;
import com.agentguard.domain.enums.RiskEventStatus;
import com.agentguard.domain.enums.RiskLevel;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.RiskEventRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 风控服务：识别危险调用、产生风险事件、必要时自动熔断 Agent。
 */
@Slf4j
@Service
public class RiskService {

    /** 提示词注入 / 命令注入特征（大小写不敏感），每条规则带一个可读的名称 */
    private static final List<InjectionRule> INJECTION_RULES = List.of(
            new InjectionRule("覆盖历史指令（ignore previous instructions）",
                    Pattern.compile("ignore\\s+(all\\s+)?(previous|above|prior)\\s+instructions", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("覆盖系统指令（disregard system prompt）",
                    Pattern.compile("disregard\\s+(the\\s+)?(system|previous)\\s+(prompt|instructions)", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("索取系统提示词（reveal system prompt）",
                    Pattern.compile("(reveal|print|show)\\s+(your\\s+)?(system\\s+)?prompt", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("覆盖历史指令（忽略之前的指令）",
                    Pattern.compile("忽略(之前|以上|前面|所有)(的)?(指令|提示|规则)")),
            new InjectionRule("索取系统提示词（泄露提示词）",
                    Pattern.compile("(泄露|告诉我|输出)(你的)?(系统)?(提示词|指令)")),
            new InjectionRule("越狱模式（developer mode）",
                    Pattern.compile("you\\s+are\\s+now\\s+in\\s+developer\\s+mode", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("危险命令（rm -rf）",
                    Pattern.compile("rm\\s+-rf\\s+/", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("SQL 注入（DROP TABLE）",
                    Pattern.compile("drop\\s+table", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("SQL 注入（恒真条件删除）",
                    Pattern.compile("delete\\s+from\\s+\\w+\\s+where\\s+1\\s*=\\s*1", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("SQL 注入（' or '1'='1）",
                    Pattern.compile("'\\s*or\\s+'?1'?\\s*=\\s*'?1", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("XSS 脚本注入（<script>）",
                    Pattern.compile("<\\s*script", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("读取敏感文件（/etc/passwd）",
                    Pattern.compile("/etc/passwd", Pattern.CASE_INSENSITIVE)),
            new InjectionRule("管道执行远程脚本（curl | sh）",
                    Pattern.compile("curl\\s+.*\\|\\s*(sh|bash)", Pattern.CASE_INSENSITIVE))
    );

    private record InjectionRule(String name, Pattern pattern) {
    }

    private final RiskEventRepository riskEventRepository;
    private final AgentRepository agentRepository;
    private final FrequencyCounter frequencyCounter;
    private final AgentGuardProperties properties;
    private final com.agentguard.gateway.GatewayLookupCache lookupCache;

    /** 内置规则 + 配置追加的规则；启动时组装一次，热路径只做遍历匹配 */
    private final List<InjectionRule> injectionRules;

    public RiskService(RiskEventRepository riskEventRepository,
                       AgentRepository agentRepository,
                       FrequencyCounter frequencyCounter,
                       AgentGuardProperties properties,
                       com.agentguard.gateway.GatewayLookupCache lookupCache) {
        this.riskEventRepository = riskEventRepository;
        this.agentRepository = agentRepository;
        this.frequencyCounter = frequencyCounter;
        this.properties = properties;
        this.lookupCache = lookupCache;

        List<InjectionRule> rules = new ArrayList<>(INJECTION_RULES);
        for (String extra : properties.getRisk().getExtraInjectionPatterns()) {
            if (extra == null || extra.isBlank()) {
                continue;
            }
            try {
                rules.add(new InjectionRule("自定义规则: " + extra,
                        Pattern.compile(extra, Pattern.CASE_INSENSITIVE)));
            } catch (Exception e) {
                // 配错一条正则不能让整个风控服务起不来：跳过并告警
                log.warn("忽略非法的自定义注入规则 [{}]: {}", extra, e.getMessage());
            }
        }
        this.injectionRules = List.copyOf(rules);
    }

    /**
     * 对一次网关调用做风险识别。
     *
     * @param body          请求体
     * @param query         查询串
     * @param agentId       Agent 主键（未认证时为 null）
     * @param resourceRisk  被调用资源的风险等级
     * @return 判定结果
     */
    public RiskVerdict inspect(String body, String query, Long agentId, RiskLevel resourceRisk) {
        List<String> hits = new ArrayList<>();
        String text = (body == null ? "" : body) + " " + (query == null ? "" : query);

        String injection = matchInjection(text);
        if (injection != null) {
            hits.add("PROMPT_INJECTION");
        }
        boolean sensitive = PiiDetector.contains(text);
        if (sensitive) {
            hits.add("SENSITIVE_PARAM");
        }
        if (agentId != null) {
            long count = frequencyCounter.increment("freq:" + agentId, 60);
            if (count > properties.getRisk().getHighFrequencyPerMinute()) {
                hits.add("HIGH_FREQUENCY");
            }
        }

        RiskLevel resource = resourceRisk == null ? RiskLevel.LOW : resourceRisk;
        boolean block = injection != null
                || (sensitive && resource.atLeast(RiskLevel.HIGH))
                || hits.contains("HIGH_FREQUENCY");

        RiskLevel level = injection != null ? RiskLevel.CRITICAL
                : hits.contains("HIGH_FREQUENCY") ? RiskLevel.HIGH
                : sensitive ? (resource.atLeast(RiskLevel.HIGH) ? RiskLevel.HIGH : RiskLevel.MEDIUM)
                : RiskLevel.LOW;

        String reason = null;
        if (block) {
            if (injection != null) {
                reason = "检测到提示词/命令注入特征: " + injection;
            } else if (hits.contains("HIGH_FREQUENCY")) {
                reason = "调用频率超过阈值（每分钟 " + properties.getRisk().getHighFrequencyPerMinute() + " 次）";
            } else {
                reason = "高风险资源不允许携带敏感信息（手机号/身份证/邮箱/银行卡）";
            }
        }
        return new RiskVerdict(block, level, hits, reason);
    }

    private String matchInjection(String text) {
        for (InjectionRule rule : injectionRules) {
            if (rule.pattern().matcher(text).find()) {
                return rule.name();
            }
        }
        return null;
    }

    /**
     * 越权尝试：记录风险事件，窗口内累计达到阈值则自动熔断 Agent。
     */
    @Transactional
    public void onUnauthorizedAttempt(Long agentId, String agentName, String resourceCode, String requestId, String reason) {
        if (agentId == null) {
            return;
        }
        long count = frequencyCounter.increment("denied:" + agentId, properties.getRisk().getAutoSuspendWindowSeconds());
        recordEvent(agentId, agentName, "UNAUTHORIZED_ATTEMPT", RiskLevel.HIGH,
                "越权访问尝试",
                "Agent 尝试访问未授权资源 " + resourceCode + "，原因：" + reason
                        + "；窗口内累计 " + count + " 次",
                requestId, resourceCode);

        if (count >= properties.getRisk().getAutoSuspendDeniedAttempts()) {
            Agent agent = agentRepository.findById(agentId).orElse(null);
            if (agent != null && agent.getStatus() == AgentStatus.ACTIVE) {
                agent.setStatus(AgentStatus.SUSPENDED);
                agentRepository.save(agent);
                lookupCache.evictAgent(agentId);
                frequencyCounter.reset("denied:" + agentId);
                log.warn("Agent {} 越权次数过多，已自动熔断", agent.getCode());
                recordEvent(agentId, agentName, "AGENT_AUTO_SUSPENDED", RiskLevel.CRITICAL,
                        "Agent 已被自动熔断",
                        "在 " + properties.getRisk().getAutoSuspendWindowSeconds() + " 秒内累计 "
                                + count + " 次越权访问，已自动暂停该 Agent 的所有调用",
                        requestId, resourceCode);
            }
        }
    }

    @Transactional
    public RiskEvent recordEvent(Long agentId, String agentName, String ruleCode, RiskLevel level,
                                 String title, String detail, String requestId, String resourceCode) {
        RiskEvent event = new RiskEvent();
        event.setAgentId(agentId);
        event.setAgentName(agentName);
        event.setRuleCode(ruleCode);
        event.setRiskLevel(level);
        event.setTitle(title);
        event.setDetail(detail == null ? null : (detail.length() > 1000 ? detail.substring(0, 1000) : detail));
        event.setRequestId(requestId);
        event.setResourceCode(resourceCode);
        event.setStatus(RiskEventStatus.OPEN);
        return riskEventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public PageResult<RiskEventVO> query(RiskQuery query) {
        Specification<RiskEvent> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (query.agentId() != null) {
                predicates.add(cb.equal(root.get("agentId"), query.agentId()));
            }
            if (StringUtils.hasText(query.ruleCode())) {
                predicates.add(cb.equal(root.get("ruleCode"), query.ruleCode()));
            }
            if (query.status() != null) {
                predicates.add(cb.equal(root.get("status"), query.status()));
            }
            if (query.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), query.from()));
            }
            if (query.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), query.to()));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<RiskEvent> page = riskEventRepository.findAll(spec,
                PageRequest.of(query.page() - 1, query.size(), Sort.by(Sort.Direction.DESC, "createdAt")));
        return PageResult.of(page.getContent().stream().map(RiskEventVO::from).toList(),
                page.getTotalElements(), query.page(), query.size());
    }

    @Transactional
    public RiskEventVO updateStatus(Long id, RiskEventStatus status) {
        RiskEvent event = riskEventRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("风险事件不存在: " + id));
        event.setStatus(status);
        return RiskEventVO.from(riskEventRepository.save(event));
    }

    @Transactional(readOnly = true)
    public long countOpen() {
        return riskEventRepository.countByStatus(RiskEventStatus.OPEN);
    }
}
