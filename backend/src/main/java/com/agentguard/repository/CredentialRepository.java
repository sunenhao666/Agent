package com.agentguard.repository;

import com.agentguard.domain.entity.Credential;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CredentialRepository extends JpaRepository<Credential, Long> {

    Optional<Credential> findByKeyId(String keyId);

    List<Credential> findByAgentIdOrderByCreatedAtDesc(Long agentId);

    long countByAgentIdAndStatus(Long agentId, com.agentguard.domain.enums.CredentialStatus status);
}
