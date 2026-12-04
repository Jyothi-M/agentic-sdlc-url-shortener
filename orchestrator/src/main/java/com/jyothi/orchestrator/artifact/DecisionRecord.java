package com.jyothi.orchestrator.artifact;

import java.time.Instant;
import java.util.List;

/** A decision with its lineage links. */
public record DecisionRecord(
        long id,
        DecisionType type,
        String actor,
        String summary,
        String rationale,
        String stageId,
        Integer generation,
        Instant createdAt,
        List<Long> inputs,
        List<Long> outputs) {}
