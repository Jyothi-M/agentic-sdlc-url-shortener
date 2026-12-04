package com.jyothi.orchestrator.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One generation of one stage in a run. */
@Entity
@Table(name = "stage_execution")
class StageExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    UUID runId;
    String stageId;
    int generation;

    @Enumerated(EnumType.STRING)
    StageState state;

    Instant notBefore;
    boolean useFallback;

    @Enumerated(EnumType.STRING)
    AwaitingKind awaitingKind;

    Instant awaitingSince;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    String shownArtifactIds;

    Long replanTriggerArtifactId;
    boolean compensated;
    Instant createdAt;
    Instant finishedAt;

    @Version
    int version;

    protected StageExecution() {}

    StageExecution(UUID runId, String stageId, int generation, Instant now) {
        this.runId = runId;
        this.stageId = stageId;
        this.generation = generation;
        this.state = StageState.PENDING;
        this.createdAt = now;
    }
}
