package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.domain.dto.PolicyEvaluateRequest;
import com.agentguard.domain.dto.PolicyEvaluateResponse;
import com.agentguard.domain.dto.PolicySaveRequest;
import com.agentguard.domain.dto.PolicyVersionVO;
import com.agentguard.domain.dto.PolicyVO;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.entity.PolicyVersion;
import com.agentguard.policy.DecisionResult;
import com.agentguard.policy.PolicyConflictDetector;
import com.agentguard.policy.PolicyEngine;
import com.agentguard.policy.PolicyCache;
import com.agentguard.policy.PolicyInvalidationPublisher;
import com.agentguard.policy.PolicyRequest;
import com.agentguard.repository.PolicyRepository;
import com.agentguard.repository.PolicyVersionRepository;
import com.agentguard.common.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 策略管理与策略模拟。任何写操作都会让本地策略缓存失效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PolicyService {

    private final PolicyRepository policyRepository;
    private final PolicyCache policyCache;
    private final PolicyEngine policyEngine;
    private final AgentService agentService;
    private final PolicyInvalidationPublisher invalidationPublisher;
    private final PolicyVersionRepository policyVersionRepository;
    private final PolicyConflictDetector policyConflictDetector;
    private final com.agentguard.config.AgentGuardProperties properties;

    /** 策略模拟结果里的时间按配置时区展示（默认 Asia/Shanghai），不写死 */
    private DateTimeFormatter timeFmt;

    @jakarta.annotation.PostConstruct
    void initFormatter() {
        timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.of(properties.getPolicy().getZoneId()));
    }

    @Transactional(readOnly = true)
    public List<PolicyVO> list() {
        return policyRepository.findAll(Sort.by(Sort.Order.desc("priority"), Sort.Order.asc("id")))
                .stream().map(PolicyVO::from).toList();
    }

    @Transactional(readOnly = true)
    public PolicyVO get(Long id) {
        return PolicyVO.from(load(id));
    }

    @Transactional
    public PolicyVO create(PolicySaveRequest request) {
        warnConflicts(request, null);
        Policy policy = new Policy();
        apply(policy, request);
        Policy saved = policyRepository.save(policy);
        snapshot(saved, "CREATE", null);
        policyCache.invalidate();
        invalidationPublisher.publish("create:" + saved.getId());
        log.info("新增策略 {}（{}）", saved.getName(), saved.getEffect());
        return PolicyVO.from(saved);
    }

    @Transactional
    public PolicyVO update(Long id, PolicySaveRequest request) {
        warnConflicts(request, id);
        Policy policy = load(id);
        apply(policy, request);
        Policy saved = policyRepository.save(policy);
        snapshot(saved, "UPDATE", null);
        policyCache.invalidate();
        invalidationPublisher.publish("update:" + id);
        return PolicyVO.from(saved);
    }

    @Transactional
    public PolicyVO updateEnabled(Long id, boolean enabled) {
        Policy policy = load(id);
        policy.setEnabled(enabled);
        Policy saved = policyRepository.save(policy);
        snapshot(saved, enabled ? "ENABLE" : "DISABLE", null);
        policyCache.invalidate();
        invalidationPublisher.publish("enabled:" + id);
        return PolicyVO.from(saved);
    }

    @Transactional
    public void delete(Long id) {
        Policy policy = load(id);
        snapshot(policy, "DELETE", null);
        policyRepository.delete(policy);
        policyCache.invalidate();
        invalidationPublisher.publish("delete:" + id);
    }

    // ---------- 版本与回滚 ----------

    @Transactional(readOnly = true)
    public List<PolicyVersionVO> versions(Long policyId) {
        return policyVersionRepository.findByPolicyIdOrderByVersionDesc(policyId).stream()
                .map(PolicyVersionVO::from)
                .toList();
    }

    /** 回滚到指定版本：把当时的内容重新应用，并留下一条 ROLLBACK 版本记录 */
    @Transactional
    public PolicyVO rollback(Long policyId, Integer version) {
        PolicyVersion target = policyVersionRepository.findByPolicyIdAndVersion(policyId, version)
                .orElseThrow(() -> BizException.notFound("策略版本不存在: " + policyId + " v" + version));
        PolicySaveRequest snapshot = JsonUtils.fromJson(target.getSnapshotJson(), PolicySaveRequest.class);
        Policy policy = policyRepository.findById(policyId)
                .orElseThrow(() -> BizException.notFound("策略不存在: " + policyId));
        apply(policy, snapshot);
        Policy saved = policyRepository.save(policy);
        snapshot(saved, "ROLLBACK", "回滚到 v" + version);
        policyCache.invalidate();
        invalidationPublisher.publish("rollback:" + policyId);
        log.info("策略 {} 已回滚到 v{}", policyId, version);
        return PolicyVO.from(saved);
    }

    /** 保存前的冲突检查：只提示不拦截 */
    @Transactional(readOnly = true)
    public List<String> checkConflicts(PolicySaveRequest request, Long excludeId) {
        return policyConflictDetector.detect(request, excludeId, policyRepository.findAll());
    }

    private void warnConflicts(PolicySaveRequest request, Long excludeId) {
        List<String> warnings = checkConflicts(request, excludeId);
        warnings.forEach(w -> log.warn("策略冲突提示：{}", w));
    }

    private void snapshot(Policy policy, String changeType, String comment) {
        int next = policyVersionRepository.findTopByPolicyIdOrderByVersionDesc(policy.getId())
                .map(v -> v.getVersion() + 1)
                .orElse(1);
        PolicyVersion version = new PolicyVersion();
        version.setPolicyId(policy.getId());
        version.setVersion(next);
        version.setChangeType(changeType);
        version.setSnapshotJson(JsonUtils.toJson(toSaveRequest(policy)));
        version.setComment(comment);
        policyVersionRepository.save(version);
    }

    private static PolicySaveRequest toSaveRequest(Policy policy) {
        return new PolicySaveRequest(policy.getName(), policy.getDescription(), policy.getPriority(),
                policy.getEffect(), policy.getSubjectType(), policy.getSubjectValue(),
                policy.getResourcePattern(), policy.getActions(), policy.getConditionsJson(), policy.isEnabled());
    }

    @Transactional(readOnly = true)
    public long countEnabled() {
        return policyRepository.findByEnabledTrueOrderByPriorityDescIdAsc().size();
    }

    /** 策略模拟：不产生任何副作用，只回答"如果这个 Agent 调这个资源，会怎么判" */
    @Transactional(readOnly = true)
    public PolicyEvaluateResponse evaluate(PolicyEvaluateRequest request) {
        Agent agent = agentService.loadByCode(request.agentCode());
        Set<String> tags = new LinkedHashSet<>(com.agentguard.domain.dto.AgentVO.splitTags(agent.getTags()));
        Instant at = parseInstant(request.at());
        PolicyRequest policyRequest = new PolicyRequest(agent.getCode(), tags,
                request.resourceCode(), request.action() == null ? "invoke" : request.action(),
                request.clientIp() == null ? "127.0.0.1" : request.clientIp(), at);
        DecisionResult result = policyEngine.evaluate(policyRequest);
        List<PolicyEvaluateResponse.MatchedPolicy> matched = result.matchedPolicies().stream()
                .map(m -> new PolicyEvaluateResponse.MatchedPolicy(m.id(), m.name(),
                        m.effect().name(), m.priority(), m.resourcePattern()))
                .toList();
        return new PolicyEvaluateResponse(result.decision(), result.reason(), matched,
                result.qpsLimit(), timeFmt.format(at));
    }

    private Policy load(Long id) {
        return policyRepository.findById(id).orElseThrow(() -> BizException.notFound("策略不存在: " + id));
    }

    private static void apply(Policy policy, PolicySaveRequest request) {
        policy.setName(request.name().trim());
        policy.setDescription(request.description());
        policy.setPriority(request.priority() == null ? 100 : request.priority());
        policy.setEffect(request.effect());
        policy.setSubjectType(request.subjectType());
        policy.setSubjectValue(request.subjectValue());
        policy.setResourcePattern(request.resourcePattern().trim());
        policy.setActions(request.actions() == null || request.actions().isBlank() ? "invoke" : request.actions());
        policy.setConditionsJson(request.conditionsJson());
        policy.setEnabled(request.enabled() == null || request.enabled());
    }

    private static Instant parseInstant(String text) {
        if (text == null || text.isBlank()) {
            return Instant.now();
        }
        try {
            return Instant.parse(text.trim());
        } catch (Exception e) {
            throw BizException.badRequest("时间格式需为 ISO-8601，例如 2026-12-17T10:00:00Z");
        }
    }
}
