package com.jyothi.orchestrator.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.ArtifactService;
import com.jyothi.orchestrator.audit.AuditLog;
import com.jyothi.orchestrator.common.ApiErrors.NotFoundException;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.RunViews.ArtifactView;
import com.jyothi.orchestrator.run.RunViews.AttemptView;
import com.jyothi.orchestrator.run.RunViews.CheckpointView;
import com.jyothi.orchestrator.run.RunViews.Question;
import com.jyothi.orchestrator.run.RunViews.RunSummary;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.RunViews.Used;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workflow.WorkflowDefinition;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only views of runs for the API, the report and tests. */
@Service
@Transactional(readOnly = true)
public class RunQueries {

    private final RunRepository runs;
    private final StageExecutionRepository executions;
    private final StageAttemptRepository attempts;
    private final WorkflowRegistry workflows;
    private final ArtifactService artifacts;
    private final AuditLog auditLog;
    private final AppClock clock;

    RunQueries(RunRepository runs, StageExecutionRepository executions, StageAttemptRepository attempts,
               WorkflowRegistry workflows, ArtifactService artifacts, AuditLog auditLog, AppClock clock) {
        this.runs = runs;
        this.executions = executions;
        this.attempts = attempts;
        this.workflows = workflows;
        this.artifacts = artifacts;
        this.auditLog = auditLog;
        this.clock = clock;
    }

    public List<RunSummary> list() {
        return runs.findAllByOrderByCreatedAtDesc().stream()
                .map(r -> new RunSummary(r.id, r.requirement, r.state, r.createdAt, r.finishedAt, r.cleanupRequired))
                .toList();
    }

    public WorkflowDefinition workflow(UUID runId) {
        return workflows.pinned(load(runId).workflowDefinitionId);
    }

    public RunView view(UUID runId) {
        WorkflowRun run = load(runId);
        WorkflowDefinition wf = workflows.pinned(run.workflowDefinitionId);
        AuditLog.Anchor anchor = auditLog.anchor(runId);
        Map<Long, List<StageAttempt>> byExecution = attempts.findByRunIdOrderByIdAsc(runId).stream()
                .collect(Collectors.groupingBy(a -> a.stageExecutionId, LinkedHashMap::new, Collectors.toList()));
        List<String> order = wf.topologicalOrder();
        List<StageExecution> all = new ArrayList<>(executions.findByRunIdOrderByIdAsc(runId));
        all.sort(Comparator.<StageExecution>comparingInt(e -> order.indexOf(e.stageId)).thenComparingInt(e -> e.generation));

        List<StageView> stages = new ArrayList<>();
        List<CheckpointView> checkpoints = new ArrayList<>();
        for (StageExecution e : all) {
            StageDefinition def = wf.stage(e.stageId);
            List<StageAttempt> own = byExecution.getOrDefault(e.id, List.of());
            Instant started = own.isEmpty() ? null : own.get(0).startedAt;
            Instant finished = e.finishedAt;
            Long duration = started == null ? null
                    : Duration.between(started, finished != null ? finished : clock.instant()).toMillis();
            String agent = own.isEmpty() ? def.agent() : own.get(own.size() - 1).agent;
            stages.add(new StageView(e.stageId, def.dependsOn(), e.state, e.generation, e.notBefore, agent, own.size(),
                    started, finished, duration, own.stream().map(a -> new AttemptView(a.attempt, a.agent, a.fallback,
                            a.outcome, a.failureReason, a.startedAt, a.finishedAt,
                            a.findings == null ? null : Json.parse(a.findings), a.model, a.inputTokens, a.outputTokens,
                            a.costUsd, a.agentDurationMs, a.numTurns)).toList()));
            if (e.state == StageState.AWAITING_APPROVAL) {
                checkpoints.add(checkpoint(e, def));
            }
        }
        Map<String, Used> budgets = new LinkedHashMap<>();
        budgets.put("agentCalls", new Used(run.agentCallsUsed, run.maxAgentCalls));
        budgets.put("retries", new Used(run.retriesUsed, run.maxRetries));
        budgets.put("replans", new Used(run.replansUsed, run.maxReplans));
        budgets.put("wallTime", new Used(activeSeconds(run), run.maxWallTimeMs / 1000));
        String prUrl = artifacts.latest(runId, "pull-request").map(p -> p.content().path("url").asText(null)).orElse(null);
        return new RunView(run.id, run.requirement, run.state, run.stateReason, run.workflowName, run.workflowVersion,
                run.baseRef, run.branch, run.createdAt, run.finishedAt, run.cleanupRequired, anchor.hash(),
                anchor.count(), budgets, run.humanWaitMs, stages, checkpoints.isEmpty() ? null : checkpoints.get(0),
                checkpoints, prUrl);
    }

    private CheckpointView checkpoint(StageExecution e, StageDefinition def) {
        List<Long> ids = new ArrayList<>();
        if (e.shownArtifactIds != null) {
            Json.parse(e.shownArtifactIds).forEach(n -> ids.add(n.asLong()));
        }
        List<ArtifactRef> shown = artifacts.findAll(ids).stream().sorted(Comparator.comparingLong(ArtifactRef::id)).toList();
        List<Question> questions = new ArrayList<>();
        String summary;
        if (e.awaitingKind == AwaitingKind.CLARIFICATION) {
            shown.stream().filter(a -> a.key().equals("ambiguity-report")).reduce((a, b) -> b).ifPresent(report -> {
                for (JsonNode q : report.content().path("openQuestions")) {
                    questions.add(new Question(q.path("id").asText(), q.path("text").asText()));
                }
            });
            summary = e.stageId + " has " + questions.size() + " open question(s)";
        } else {
            summary = e.stageId + " (generation " + e.generation + ") needs approval of " + shown.size() + " artifact version(s)";
        }
        return new CheckpointView(e.awaitingKind, e.stageId, e.generation, e.awaitingSince, summary, def.reworkTarget(),
                shown.stream().map(a -> new ArtifactView(a.id(), a.key(), a.version(), a.sha256(), a.content())).toList(),
                questions);
    }

    private long activeSeconds(WorkflowRun run) {
        Instant end = run.finishedAt != null ? run.finishedAt : clock.instant();
        Duration total = Duration.between(run.createdAt, end).minusMillis(run.humanWaitMs);
        if (run.waitingSince != null && run.finishedAt == null) {
            total = total.minus(Duration.between(run.waitingSince, end));
        }
        return Math.max(0, total.toSeconds());
    }

    private WorkflowRun load(UUID runId) {
        return runs.findById(runId).orElseThrow(() -> new NotFoundException("run " + runId + " not found"));
    }
}
