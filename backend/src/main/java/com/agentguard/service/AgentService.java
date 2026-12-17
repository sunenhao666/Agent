package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.AgentSaveRequest;
import com.agentguard.domain.dto.AgentVO;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.enums.AgentStatus;
import com.agentguard.domain.enums.CredentialStatus;
import com.agentguard.gateway.GatewayLookupCache;
import com.agentguard.repository.AgentRepository;
import com.agentguard.repository.CredentialRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent 管理。
 */
@Service
@RequiredArgsConstructor
public class AgentService {

    private final AgentRepository agentRepository;
    private final CredentialRepository credentialRepository;
    private final GatewayLookupCache lookupCache;

    @Transactional(readOnly = true)
    public PageResult<AgentVO> query(String keyword, AgentStatus status, int page, int size) {
        Specification<Agent> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(keyword)) {
                String like = "%" + keyword.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("code")), like),
                        cb.like(cb.lower(root.get("name")), like),
                        cb.like(cb.lower(cb.coalesce(root.get("owner"), "")), like)));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<Agent> result = agentRepository.findAll(spec,
                PageRequest.of(Math.max(page, 1) - 1, Math.min(Math.max(size, 1), 200),
                        Sort.by(Sort.Direction.DESC, "createdAt")));
        List<AgentVO> items = result.getContent().stream()
                .map(a -> AgentVO.from(a, credentialRepository.countByAgentIdAndStatus(a.getId(), CredentialStatus.ACTIVE)))
                .toList();
        return PageResult.of(items, result.getTotalElements(), Math.max(page, 1), size);
    }

    @Transactional(readOnly = true)
    public AgentVO get(Long id) {
        Agent agent = load(id);
        return AgentVO.from(agent, credentialRepository.countByAgentIdAndStatus(id, CredentialStatus.ACTIVE));
    }

    @Transactional(readOnly = true)
    public Agent load(Long id) {
        return agentRepository.findById(id).orElseThrow(() -> BizException.notFound("Agent 不存在: " + id));
    }

    @Transactional(readOnly = true)
    public Agent loadByCode(String code) {
        return agentRepository.findByCode(code).orElseThrow(() -> BizException.notFound("Agent 不存在: " + code));
    }

    @Transactional
    public AgentVO create(AgentSaveRequest request) {
        if (agentRepository.existsByCode(request.code())) {
            throw BizException.conflict("Agent 编码已存在: " + request.code());
        }
        Agent agent = new Agent();
        apply(agent, request);
        agent.setStatus(AgentStatus.ACTIVE);
        return AgentVO.from(agentRepository.save(agent), 0);
    }

    @Transactional
    public AgentVO update(Long id, AgentSaveRequest request) {
        Agent agent = load(id);
        if (!agent.getCode().equals(request.code()) && agentRepository.existsByCode(request.code())) {
            throw BizException.conflict("Agent 编码已存在: " + request.code());
        }
        apply(agent, request);
        AgentVO vo = AgentVO.from(agentRepository.save(agent),
                credentialRepository.countByAgentIdAndStatus(id, CredentialStatus.ACTIVE));
        lookupCache.evictAgent(id);
        return vo;
    }

    @Transactional
    public AgentVO updateStatus(Long id, AgentStatus status) {
        Agent agent = load(id);
        agent.setStatus(status);
        AgentVO vo = AgentVO.from(agentRepository.save(agent),
                credentialRepository.countByAgentIdAndStatus(id, CredentialStatus.ACTIVE));
        lookupCache.evictAgent(id);
        return vo;
    }

    @Transactional
    public void delete(Long id) {
        Agent agent = load(id);
        List<com.agentguard.domain.entity.Credential> credentials = credentialRepository.findByAgentIdOrderByCreatedAtDesc(id);
        if (!credentials.isEmpty()) {
            throw BizException.conflict("该 Agent 下仍有凭据，请先吊销并删除凭据");
        }
        agentRepository.delete(agent);
        lookupCache.evictAgent(id);
    }

    private static void apply(Agent agent, AgentSaveRequest request) {
        agent.setCode(request.code().trim());
        agent.setName(request.name().trim());
        agent.setDescription(request.description());
        agent.setOwner(request.owner());
        agent.setTags(request.tags());
        if (request.maxQps() != null) {
            agent.setMaxQps(request.maxQps());
        }
    }
}
