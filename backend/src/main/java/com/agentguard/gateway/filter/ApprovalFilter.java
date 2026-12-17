package com.agentguard.gateway.filter;

import com.agentguard.common.BizException;
import com.agentguard.domain.entity.ApprovalTicket;
import com.agentguard.domain.enums.Decision;
import com.agentguard.gateway.AgentContext;
import com.agentguard.gateway.FilterResult;
import com.agentguard.gateway.GatewayFilter;
import com.agentguard.service.ApprovalService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 审批过滤器：标记了 requireApproval 的资源，必须先拿到人工批准。
 *
 * <p>位置在策略之后：策略负责"允不允许这个 Agent 碰这个资源"，
 * 审批负责"这次具体调用要不要人点头"。两者是不同层次的问题。
 *
 * <p>交互：
 * <ol>
 *     <li>首次调用：返回 202 + {@code X-AgentGuard-Approval-Id}，不转发上游；</li>
 *     <li>管理员批准后，Agent 带同一个单号重试（请求体必须一致）；</li>
 *     <li>校验通过则放行，审批单置为 USED，不能二次使用。</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovalFilter implements GatewayFilter {

    public static final String APPROVAL_HEADER = "x-agentguard-approval-id";

    private final ApprovalService approvalService;

    @Override
    public int getOrder() {
        return 35;
    }

    @Override
    public FilterResult apply(AgentContext ctx) {
        if (ctx.getResource() == null || !ctx.getResource().isRequireApproval()) {
            return FilterResult.continueChain();
        }
        String bodyHash = ApprovalService.bodyHash(ctx.getBody());
        String ticketNo = ctx.getHeaders().get(APPROVAL_HEADER);

        if (StringUtils.hasText(ticketNo)) {
            try {
                approvalService.validateAndConsume(ticketNo, ctx.getAgent().getId(),
                        ctx.getResourceCode(), bodyHash);
                ctx.getResponseHeaders().put("X-AgentGuard-Approval-Used", ticketNo);
                return FilterResult.continueChain();
            } catch (BizException e) {
                ctx.setBlockedBy("APPROVAL");
                ctx.setDecision(Decision.DENY);
                return FilterResult.reject(403, e.getMessage());
            }
        }

        ApprovalTicket ticket = approvalService.createOrReuse(ctx);
        ctx.setBlockedBy("APPROVAL");
        // 审批中按拒绝计入审计统计，避免"待审批"被算成放行
        ctx.setDecision(Decision.DENY);
        ctx.getResponseHeaders().put("X-AgentGuard-Approval-Id", ticket.getTicketNo());
        return FilterResult.reject(202, "该操作需要人工审批：审批单号 " + ticket.getTicketNo()
                + "，请在管理台批准后携带 X-AgentGuard-Approval-Id 重试（请求体需保持一致）");
    }
}
