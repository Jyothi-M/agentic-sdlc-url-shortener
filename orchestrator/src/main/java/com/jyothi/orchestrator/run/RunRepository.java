package com.jyothi.orchestrator.run;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface RunRepository extends JpaRepository<WorkflowRun, UUID> {

    /** {@code SELECT … FOR UPDATE}: serializes every transition of one run. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from WorkflowRun r where r.id = ?1")
    Optional<WorkflowRun> lock(UUID id);

    List<WorkflowRun> findByStateNotIn(Collection<RunState> states);

    List<WorkflowRun> findAllByOrderByCreatedAtDesc();
}
