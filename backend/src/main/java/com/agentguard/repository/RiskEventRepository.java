package com.agentguard.repository;

import com.agentguard.domain.entity.RiskEvent;
import com.agentguard.domain.enums.RiskEventStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface RiskEventRepository extends JpaRepository<RiskEvent, Long>, JpaSpecificationExecutor<RiskEvent> {

    long countByStatus(RiskEventStatus status);

    long countByCreatedAtAfter(java.time.Instant since);
}
