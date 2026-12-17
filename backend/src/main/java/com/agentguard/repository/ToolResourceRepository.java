package com.agentguard.repository;

import com.agentguard.domain.entity.ToolResource;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

public interface ToolResourceRepository extends JpaRepository<ToolResource, Long>, JpaSpecificationExecutor<ToolResource> {

    Optional<ToolResource> findByCode(String code);

    boolean existsByCode(String code);
}
