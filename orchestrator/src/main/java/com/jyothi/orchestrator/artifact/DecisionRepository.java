package com.jyothi.orchestrator.artifact;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface DecisionRepository extends JpaRepository<Decision, Long> {
    List<Decision> findByRunIdOrderByIdAsc(UUID runId);
}
