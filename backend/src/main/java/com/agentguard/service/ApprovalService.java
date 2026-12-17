package com.agentguard.service;

import com.agentguard.common.BizException;
import com.agentguard.common.IdUtils;
import com.agentguard.common.JsonUtils;
import com.agentguard.common.PageResult;
import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.dto.ApprovalVO;
import com.agentguard.domain.entity.ApprovalTicket;
import com.agentguard.domain.enums.ApprovalStatus;
import com.agentguard.gateway.AgentContext;
import com.agentguard.repository.ApprovalTicketRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 高危操作审批：把"AI 自己就能干的高危动作"变成"必须有人点头"。
 *
 * <p>这是 AI Agent 落地时非常关键的一环：模型可能因为提示词注入、幻觉或被诱导，
 * 发起删除、转账这类不可逆操作。审批流提供了"人在回路（human-in-the-loop）"的兜底。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final ApprovalTicketRepository approvalTicketRepository;
    private final AgentGuardProperties properties;

    /** 计算请求体哈希，用于"审批的是这一次调用" */
    public static String bodyHash(String body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((body == null ? "" : body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("计算请求体哈希失败", e);
        }
    }

    /**
     * 生成（或复用）待审批单。
     * 同一 Agent + 同一资源 + 同一请求体只保留一张 PENDING 单，避免刷单把审批人淹掉。
     */
    @Transactional
    public ApprovalTicket createOrReuse(AgentContext ctx) {
        String hash = bodyHash(ctx.getBody());
        Instant now = Instant.now();
        return approvalTicketRepository
                .findFirstByAgentIdAndResourceCodeAndBodyHashAndStatusOrderByCreatedAtDesc(
                        ctx.getAgent().getId(), ctx.getResourceCode(), hash, ApprovalStatus.PENDING)
                .filter(t -> t.getExpiresAt() == null || t.getExpiresAt().isAfter(now))
                .orElseGet(() -> {
                    ApprovalTicket ticket = new ApprovalTicket();
                    ticket.setTicketNo("APV-" + IdUtils.randomString(16).toUpperCase());
                    ticket.setAgentId(ctx.getAgent().getId());
                    ticket.setAgentName(ctx.getAgent().getName());
                    ticket.setResourceCode(ctx.getResourceCode());
                    ticket.setBodyHash(hash);
                    ticket.setRequestSummary(JsonUtils.truncate(ctx.getBody(),
                            properties.getGateway().getSummaryMaxLength()));
                    ticket.setRequestId(ctx.getRequestId());
                    ticket.setStatus(ApprovalStatus.PENDING);
                    ticket.setExpiresAt(now.plusSeconds(properties.getApproval().getTtlSeconds()));
                    ApprovalTicket saved = approvalTicketRepository.save(ticket);
                    log.info("生成高危操作审批单 {}：agent={} resource={}",
                            saved.getTicketNo(), saved.getAgentName(), saved.getResourceCode());
                    return saved;
                });
    }

    /** 校验并消费一张已批准的审批单（只能消费一次） */
    @Transactional
    public ApprovalTicket validateAndConsume(String ticketNo, Long agentId, String resourceCode, String bodyHash) {
        ApprovalTicket ticket = approvalTicketRepository.findByTicketNo(ticketNo)
                .orElseThrow(() -> BizException.forbidden("审批单不存在: " + ticketNo));
        expireIfNeeded(ticket);

        if (ticket.getStatus() != ApprovalStatus.APPROVED) {
            throw BizException.forbidden("审批单状态为 " + ticket.getStatus() + "，不可使用");
        }
        if (!ticket.getAgentId().equals(agentId) || !ticket.getResourceCode().equals(resourceCode)) {
            throw BizException.forbidden("审批单与当前调用不匹配（Agent 或资源不同）");
        }
        if (!ticket.getBodyHash().equals(bodyHash)) {
            throw BizException.forbidden("审批单与当前请求体不一致，禁止更换参数后复用审批结果");
        }
        ticket.setStatus(ApprovalStatus.USED);
        ticket.setUsedAt(Instant.now());
        return approvalTicketRepository.save(ticket);
    }

    @Transactional
    public ApprovalVO approve(String ticketNo, String approver, String comment) {
        ApprovalTicket ticket = load(ticketNo);
        expireIfNeeded(ticket);
        if (ticket.getStatus() != ApprovalStatus.PENDING) {
            throw BizException.conflict("只有待审批的单可以批准，当前状态: " + ticket.getStatus());
        }
        ticket.setStatus(ApprovalStatus.APPROVED);
        ticket.setApprover(approver);
        ticket.setComment(comment);
        ticket.setDecidedAt(Instant.now());
        // 批准后给一个较短的执行窗口，避免"批了之后很久才执行"
        ticket.setExpiresAt(Instant.now().plusSeconds(properties.getApproval().getTtlSeconds()));
        log.info("审批单 {} 已批准，审批人={}", ticketNo, approver);
        return ApprovalVO.from(approvalTicketRepository.save(ticket));
    }

    @Transactional
    public ApprovalVO reject(String ticketNo, String approver, String comment) {
        ApprovalTicket ticket = load(ticketNo);
        expireIfNeeded(ticket);
        if (ticket.getStatus() != ApprovalStatus.PENDING) {
            throw BizException.conflict("只有待审批的单可以拒绝，当前状态: " + ticket.getStatus());
        }
        ticket.setStatus(ApprovalStatus.REJECTED);
        ticket.setApprover(approver);
        ticket.setComment(comment);
        ticket.setDecidedAt(Instant.now());
        log.info("审批单 {} 已拒绝，审批人={}", ticketNo, approver);
        return ApprovalVO.from(approvalTicketRepository.save(ticket));
    }

    @Transactional(readOnly = true)
    public PageResult<ApprovalVO> query(ApprovalStatus status, Long agentId, int page, int size) {
        Specification<ApprovalTicket> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (agentId != null) {
                predicates.add(cb.equal(root.get("agentId"), agentId));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
        Page<ApprovalTicket> result = approvalTicketRepository.findAll(spec,
                PageRequest.of(Math.max(page, 1) - 1, Math.min(Math.max(size, 1), 200),
                        Sort.by(Sort.Direction.DESC, "createdAt")));
        return PageResult.of(result.getContent().stream().map(ApprovalVO::from).toList(),
                result.getTotalElements(), Math.max(page, 1), size);
    }

    @Transactional(readOnly = true)
    public long countPending() {
        return approvalTicketRepository.countByStatus(ApprovalStatus.PENDING);
    }

    private ApprovalTicket load(String ticketNo) {
        return approvalTicketRepository.findByTicketNo(ticketNo)
                .orElseThrow(() -> BizException.notFound("审批单不存在: " + ticketNo));
    }

    private void expireIfNeeded(ApprovalTicket ticket) {
        if ((ticket.getStatus() == ApprovalStatus.PENDING || ticket.getStatus() == ApprovalStatus.APPROVED)
                && ticket.getExpiresAt() != null && ticket.getExpiresAt().isBefore(Instant.now())) {
            ticket.setStatus(ApprovalStatus.EXPIRED);
            approvalTicketRepository.save(ticket);
        }
    }

    /** 审批窗口时长（供前端展示） */
    public Duration ttl() {
        return Duration.ofSeconds(properties.getApproval().getTtlSeconds());
    }
}
