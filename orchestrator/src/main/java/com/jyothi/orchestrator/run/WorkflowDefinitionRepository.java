package com.jyothi.orchestrator.run;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface WorkflowDefinitionRepository extends JpaRepository<WorkflowDefinitionRecord, Long> {

    Optional<WorkflowDefinitionRecord> findByNameAndVersionAndSha256(String name, int version, String sha256);
}
