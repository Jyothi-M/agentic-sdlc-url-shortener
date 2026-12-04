package com.jyothi.orchestrator.approval;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface HumanActionRepository extends JpaRepository<HumanAction, Long> {
    List<HumanAction> findByRunIdOrderByIdAsc(UUID runId);
}
