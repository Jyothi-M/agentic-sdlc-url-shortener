package com.jyothi.orchestrator.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A run. Mutated only by the engine, under the run-row lock. */
@Entity
@Table(name = "workflow_run")
class WorkflowRun {

    @Id
    UUID id;

    String requirement;
    Long workflowDefinitionId;
    String workflowName;
    int workflowVersion;

    @Enumerated(EnumType.STRING)
    RunState state;

    String stateReason;

    @Enumerated(EnumType.STRING)
    RunState pendingOutcome;

    String baseRef;
    String branch;
    int replansUsed;
    int retriesUsed;
    int agentCallsUsed;
    long maxWallTimeMs;
    int maxAgentCalls;
    int maxRetries;
    int maxReplans;
    long humanWaitMs;
    Instant waitingSince;
    boolean cleanupRequired;

    /** Maintained by the audit log via SQL in the same transaction; never written through JPA. */
    @Column(insertable = false, updatable = false)
    String auditHeadHash;

    @Column(insertable = false, updatable = false)
    Integer auditEventCount;

    Instant createdAt;
    Instant updatedAt;
    Instant finishedAt;

    protected WorkflowRun() {}

    WorkflowRun(UUID id, String requirement, Long workflowDefinitionId, String workflowName, int workflowVersion,
                String baseRef, String branch, RunBudgets budgets, Instant now) {
        this.id = id;
        this.requirement = requirement;
        this.workflowDefinitionId = workflowDefinitionId;
        this.workflowName = workflowName;
        this.workflowVersion = workflowVersion;
        this.state = RunState.CREATED;
        this.baseRef = baseRef;
        this.branch = branch;
        this.maxWallTimeMs = budgets.maxWallTime().toMillis();
        this.maxAgentCalls = budgets.maxAgentCalls();
        this.maxRetries = budgets.maxRetries();
        this.maxReplans = budgets.maxReplans();
        this.createdAt = now;
        this.updatedAt = now;
    }
}
