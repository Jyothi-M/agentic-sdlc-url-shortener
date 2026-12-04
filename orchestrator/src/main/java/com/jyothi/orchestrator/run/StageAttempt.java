package com.jyothi.orchestrator.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One attempt (entry gates → agent → exit gates) of a stage generation. */
@Entity
@Table(name = "stage_attempt")
class StageAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    Long id;

    Long stageExecutionId;
    UUID runId;
    String stageId;
    int generation;
    int attempt;
    String agent;
    boolean fallback;

    @Enumerated(EnumType.STRING)
    AttemptOutcome outcome;

    String failureReason;
    boolean hardFailure;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    String findings;

    String model;
    long inputTokens;
    long outputTokens;
    String promptSha256;
    Double costUsd;
    long agentDurationMs;
    int numTurns;
    Instant startedAt;
    Instant finishedAt;

    protected StageAttempt() {}

    StageAttempt(StageExecution execution, int attempt, String agent, boolean fallback, Instant now) {
        this.stageExecutionId = execution.id;
        this.runId = execution.runId;
        this.stageId = execution.stageId;
        this.generation = execution.generation;
        this.attempt = attempt;
        this.agent = agent;
        this.fallback = fallback;
        this.outcome = AttemptOutcome.RUNNING;
        this.startedAt = now;
    }
}
