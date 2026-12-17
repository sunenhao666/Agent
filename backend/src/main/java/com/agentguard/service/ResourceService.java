package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.common.PageResult;
import com.agentguard.domain.dto.ResourceSaveRequest;
import com.agentguard.domain.dto.ResourceVO;
import com.agentguard.domain.entity.ToolResource;
import com.agentguard.domain.enums.ResourceType;
import com.agentguard.domain.enums.RiskLevel;
import com.agentguard.repository.ToolResourceRepository;
import com.agentguard.gateway.GatewayLookupCache;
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
 * 资源（工具/接口）注册管理。
 */
@Service
@RequiredArgsConstructor
public class ResourceService {

    private final ToolResourceRepository resourceRepository;
    private final GatewayLookupCache lookupCache;

    @Transactional(readOnly = true)
    public PageResult<ResourceVO> query(String keyword, ResourceType type, RiskLevel riskLevel, int page, int size) {
        Specification<ToolResource> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(keyword)) {
                String like = "%" + keyword.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("code")), like),
                        cb.like(cb.lower(root.get("name")), like)));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (riskLevel != null) {
                predicates.add(cb.equal(root.get("riskLevel"), riskLevel));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<ToolResource> result = resourceRepository.findAll(spec,
                PageRequest.of(Math.max(page, 1) - 1, Math.min(Math.max(size, 1), 200),
                        Sort.by(Sort.Direction.ASC, "code")));
        return PageResult.of(result.getContent().stream().map(ResourceVO::from).toList(),
                result.getTotalElements(), Math.max(page, 1), size);
    }

    @Transactional(readOnly = true)
    public List<ResourceVO> listAll() {
        return resourceRepository.findAll(Sort.by(Sort.Direction.ASC, "code")).stream()
                .map(ResourceVO::from).toList();
    }

    @Transactional(readOnly = true)
    public ToolResource loadByCode(String code) {
        return resourceRepository.findByCode(code).orElseThrow(() -> BizException.notFound("资源不存在: " + code));
    }

    @Transactional
    public ResourceVO create(ResourceSaveRequest request) {
        if (resourceRepository.existsByCode(request.code())) {
            throw BizException.conflict("资源编码已存在: " + request.code());
        }
        ToolResource resource = new ToolResource();
        apply(resource, request);
        return ResourceVO.from(resourceRepository.save(resource));
    }

    @Transactional
    public ResourceVO update(Long id, ResourceSaveRequest request) {
        ToolResource resource = resourceRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("资源不存在: " + id));
        if (!resource.getCode().equals(request.code()) && resourceRepository.existsByCode(request.code())) {
            throw BizException.conflict("资源编码已存在: " + request.code());
        }
        apply(resource, request);
        ToolResource saved = resourceRepository.save(resource);
        lookupCache.evictResource(saved.getCode());
        return ResourceVO.from(saved);
    }

    @Transactional
    public void delete(Long id) {
        ToolResource resource = resourceRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("资源不存在: " + id));
        lookupCache.evictResource(resource.getCode());
        resourceRepository.delete(resource);
    }

    @Transactional(readOnly = true)
    public long count() {
        return resourceRepository.count();
    }

    private static void apply(ToolResource resource, ResourceSaveRequest request) {
        if (!request.upstreamUrl().startsWith("http://") && !request.upstreamUrl().startsWith("https://")) {
            throw BizException.badRequest("上游地址必须以 http:// 或 https:// 开头");
        }
        resource.setCode(request.code().trim());
        resource.setName(request.name().trim());
        resource.setType(request.type());
        resource.setHttpMethod(request.httpMethod() == null ? "POST" : request.httpMethod().toUpperCase());
        resource.setUpstreamUrl(request.upstreamUrl().trim());
        resource.setRiskLevel(request.riskLevel() == null ? RiskLevel.LOW : request.riskLevel());
        resource.setPiiMasking(Boolean.TRUE.equals(request.piiMasking()));
        resource.setTimeoutMs(request.timeoutMs() == null ? 8000 : request.timeoutMs());
        resource.setMaxQps(request.maxQps() == null ? 100 : request.maxQps());
        resource.setRequireApproval(Boolean.TRUE.equals(request.requireApproval()));
        resource.setTags(request.tags());
        resource.setDescription(request.description());
        resource.setEnabled(request.enabled() == null || request.enabled());
    }
}
