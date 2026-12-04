package com.jyothi.orchestrator.run;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface StageExecutionRepository extends JpaRepository<StageExecution, Long> {

    List<StageExecution> findByRunIdOrderByIdAsc(UUID runId);
}
