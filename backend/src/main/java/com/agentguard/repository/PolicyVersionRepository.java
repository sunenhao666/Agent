package com.agentguard.repository;

import com.agentguard.domain.entity.PolicyVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PolicyVersionRepository extends JpaRepository<PolicyVersion, Long> {

    List<PolicyVersion> findByPolicyIdOrderByVersionDesc(Long policyId);

    Optional<PolicyVersion> findTopByPolicyIdOrderByVersionDesc(Long policyId);

    Optional<PolicyVersion> findByPolicyIdAndVersion(Long policyId, Integer version);
}
