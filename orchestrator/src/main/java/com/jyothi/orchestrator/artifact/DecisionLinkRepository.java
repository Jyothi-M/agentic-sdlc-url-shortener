package com.jyothi.orchestrator.artifact;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface DecisionLinkRepository extends JpaRepository<DecisionLink, DecisionLink.Key> {
    @Query("select l from DecisionLink l where l.decisionId in (select d.id from Decision d where d.runId = ?1)")
    List<DecisionLink> findByRun(UUID runId);
}
