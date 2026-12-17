package com.agentguard.repository;

import com.agentguard.domain.entity.ApprovalTicket;
import com.agentguard.domain.enums.ApprovalStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.Instant;
import java.util.Optional;

public interface ApprovalTicketRepository extends JpaRepository<ApprovalTicket, Long>,
        JpaSpecificationExecutor<ApprovalTicket> {

    Optional<ApprovalTicket> findByTicketNo(String ticketNo);

    Optional<ApprovalTicket> findFirstByAgentIdAndResourceCodeAndBodyHashAndStatusOrderByCreatedAtDesc(
            Long agentId, String resourceCode, String bodyHash, ApprovalStatus status);

    long countByStatus(ApprovalStatus status);

    long countByStatusAndExpiresAtBefore(ApprovalStatus status, Instant time);
}
