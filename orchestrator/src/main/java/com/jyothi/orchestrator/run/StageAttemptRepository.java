package com.jyothi.orchestrator.run;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface StageAttemptRepository extends JpaRepository<StageAttempt, Long> {

    List<StageAttempt> findByRunIdOrderByIdAsc(UUID runId);

    List<StageAttempt> findByStageExecutionIdOrderByAttemptAsc(Long stageExecutionId);
}
