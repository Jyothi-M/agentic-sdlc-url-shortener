package com.jyothi.orchestrator.run;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** API views of runs. Field names follow docs/ARCHITECTURE.md §16 "Response fields the dashboard reads". */
public final class RunViews {

    private RunViews() {}

    /** An entry of {@code GET /api/v1/runs}. */
    public record RunSummary(UUID id, String requirement, RunState state, Instant createdAt, Instant finishedAt,
                             boolean cleanupRequired) {}

    /** {@code GET /api/v1/runs/{id}}. {@code wallTime} budget values are in seconds. */
    public record RunView(
            UUID id,
            String requirement,
            RunState state,
            String stateReason,
            String workflowName,
            int workflowVersion,
            String baseRef,
            String branch,
            Instant createdAt,
            Instant finishedAt,
            boolean cleanupRequired,
            String auditHeadHash,
            int auditEventCount,
            Map<String, Used> budgets,
            long humanWaitMs,
            List<StageView> stages,
            CheckpointView pendingCheckpoint,
            List<CheckpointView> pendingCheckpoints,
            String pullRequestUrl) {}

    public record Used(Number used, Number max) {}

    /** One generation of a stage; earlier (INVALIDATED) generations are included, oldest first. */
    public record StageView(
            String stageId,
            List<String> dependsOn,
            StageState state,
            int generation,
            Instant notBefore,
            String agent,
            int attemptCount,
            Instant startedAt,
            Instant finishedAt,
            Long durationMs,
            List<AttemptView> attempts) {}

    public record AttemptView(int attempt, String agent, boolean fallback, AttemptOutcome outcome, String failureReason,
                              Instant startedAt, Instant finishedAt, JsonNode findings, String model,
                              long inputTokens, long outputTokens, Double costUsd, long agentDurationMs,
                              int numTurns) {}

    public record CheckpointView(
            AwaitingKind type,
            String stageId,
            int generation,
            Instant since,
            String summary,
            String reworkTarget,
            List<ArtifactView> artifacts,
            List<Question> questions) {}

    public record ArtifactView(long id, String key, int version, String sha256, JsonNode content) {}

    public record Question(String id, String text) {}
}
