package com.jyothi.orchestrator.artifact;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "decision")
class Decision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    UUID runId;

    @Enumerated(EnumType.STRING)
    DecisionType type;

    String actor;
    String summary;
    String rationale;
    String stageId;
    Integer generation;
    Instant createdAt;

    protected Decision() {}

    Decision(UUID runId, DecisionType type, String actor, String summary, String rationale, String stageId,
             Integer generation, Instant createdAt) {
        this.runId = runId;
        this.type = type;
        this.actor = actor;
        this.summary = summary;
        this.rationale = rationale;
        this.stageId = stageId;
        this.generation = generation;
        this.createdAt = createdAt;
    }
}
