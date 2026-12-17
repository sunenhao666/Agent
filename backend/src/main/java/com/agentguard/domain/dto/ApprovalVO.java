package com.agentguard.domain.dto;

import com.agentguard.domain.entity.ApprovalTicket;
import com.agentguard.domain.enums.ApprovalStatus;

import java.time.Instant;

public record ApprovalVO(
        Long id,
        String ticketNo,
        Long agentId,
        String agentName,
        String resourceCode,
        String bodyHash,
        String requestSummary,
        String requestId,
        ApprovalStatus status,
        String approver,
        String comment,
        Instant decidedAt,
        Instant expiresAt,
        Instant usedAt,
        Instant createdAt
) {
    public static ApprovalVO from(ApprovalTicket t) {
        return new ApprovalVO(t.getId(), t.getTicketNo(), t.getAgentId(), t.getAgentName(), t.getResourceCode(),
                t.getBodyHash(), t.getRequestSummary(), t.getRequestId(), t.getStatus(), t.getApprover(),
                t.getComment(), t.getDecidedAt(), t.getExpiresAt(), t.getUsedAt(), t.getCreatedAt());
    }
}
