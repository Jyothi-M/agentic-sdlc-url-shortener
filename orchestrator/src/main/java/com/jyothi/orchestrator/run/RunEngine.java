package com.jyothi.orchestrator.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.AgentRegistry;
import com.jyothi.orchestrator.agent.Budget;
import com.jyothi.orchestrator.agent.Feedback;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.ProducedDecision;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactProducer;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.ArtifactService;
import com.jyothi.orchestrator.artifact.DecisionService;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.audit.AuditLog;
import com.jyothi.orchestrator.common.Actors;
import com.jyothi.orchestrator.common.ApiErrors.BadRequestException;
import com.jyothi.orchestrator.common.ApiErrors.ConflictException;
import com.jyothi.orchestrator.common.ApiErrors.NotFoundException;
import com.jyothi.orchestrator.common.ApiErrors.UnavailableException;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workflow.ApprovalMode;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workflow.WorkflowDefinition;
import com.jyothi.orchestrator.workspace.PullRequestInfo;
import com.jyothi.orchestrator.workspace.Workspace;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The run engine (docs/ARCHITECTURE.md §4–§9).
 *
 * <p><b>Persist-then-act.</b> Every transition happens in {@link #withLock}: one transaction holding
 * {@code SELECT … FOR UPDATE} on the run row. Outward actions (submitting an attempt, interrupting an agent,
 * compensations) are queued on the {@link Session} and run only after the transaction commits, so the database is
 * always the source of truth and a crash at any point is recoverable ({@link #recover}). Agents run outside
 * transactions; only their results are committed ({@link #complete}).
 */
@Service
public class RunEngine {

    private static final Logger log = LoggerFactory.getLogger(RunEngine.class);
    private static final Set<RunState> TERMINAL = EnumSet.of(RunState.SUCCEEDED, RunState.FAILED, RunState.HALTED,
            RunState.ROLLED_BACK);
    private static final int COMPENSATION_TRIES = 3;

    private final TransactionTemplate tx;
    private final EntityManager em;
    private final RunRepository runs;
    private final StageExecutionRepository executions;
    private final StageAttemptRepository attempts;
    private final WorkflowRegistry workflows;
    private final ArtifactService artifacts;
    private final DecisionService decisions;
    private final AuditLog auditLog;
    private final AppClock clock;
    private final AppProperties props;
    private final StageScheduler scheduler;
    private final AttemptRunner attemptRunner;
    private final Workspace workspace;
    private final KillSwitch killSwitch;
    private final ApplicationEventPublisher publisher;
    private final Set<UUID> terminating = ConcurrentHashMap.newKeySet();
    private final Random random = new Random();

    RunEngine(TransactionTemplate tx, EntityManager em, RunRepository runs, StageExecutionRepository executions,
              StageAttemptRepository attempts, WorkflowRegistry workflows, ArtifactService artifacts,
              DecisionService decisions, AuditLog auditLog, AppClock clock, AppProperties props,
              StageScheduler scheduler, AttemptRunner attemptRunner, Workspace workspace, KillSwitch killSwitch,
              ApplicationEventPublisher publisher) {
        this.tx = tx;
        this.em = em;
        this.runs = runs;
        this.executions = executions;
        this.attempts = attempts;
        this.workflows = workflows;
        this.artifacts = artifacts;
        this.decisions = decisions;
        this.auditLog = auditLog;
        this.clock = clock;
        this.props = props;
        this.scheduler = scheduler;
        this.attemptRunner = attemptRunner;
        this.workspace = workspace;
        this.killSwitch = killSwitch;
        this.publisher = publisher;
    }

    // ------------------------------------------------------------------------------------------------ sessions

    /** State loaded under the run lock, plus the actions and events to release once the transaction commits. */
    final class Session {
        final WorkflowRun run;
        final WorkflowDefinition wf;
        final Instant now;
        final Map<String, StageExecution> current = new LinkedHashMap<>();
        final List<Runnable> after = new ArrayList<>();
        final List<RunEvent> events = new ArrayList<>();
        int permits;

        Session(WorkflowRun run, WorkflowDefinition wf, Instant now) {
            this.run = run;
            this.wf = wf;
            this.now = now;
        }

        UUID id() {
            return run.id;
        }

        StageDefinition def(StageExecution e) {
            return wf.stage(e.stageId);
        }

        void event(RunEvent.Type type, String stageId, String outcome) {
            events.add(RunEvent.of(run.id, type, stageId, outcome));
        }
    }

    <T> T withLock(UUID runId, Function<Session, T> body) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("engine transactions must not be nested");
        }
        Session[] holder = new Session[1];
        T result;
        try {
            result = tx.execute(status -> {
                WorkflowRun run = runs.lock(runId).orElseThrow(() -> new NotFoundException("run " + runId + " not found"));
                Session s = new Session(run, workflows.pinned(run.workflowDefinitionId), clock.instant());
                executions.findByRunIdOrderByIdAsc(runId).stream()
                        .filter(e -> e.state != StageState.INVALIDATED)
                        .forEach(e -> s.current.put(e.stageId, e));
                holder[0] = s;
                T value = body.apply(s);
                run.updatedAt = s.now;
                return value;
            });
        } catch (RuntimeException e) {
            if (holder[0] != null) {
                for (int i = 0; i < holder[0].permits; i++) {
                    scheduler.abandon();
                }
            }
            throw e;
        }
        Session s = holder[0];
        s.events.forEach(publisher::publishEvent);
        publisher.publishEvent(RunEvent.of(runId, RunEvent.Type.CHANGED, null, null));
        s.after.forEach(Runnable::run);
        return result;
    }

    // ------------------------------------------------------------------------------------------------ public API

    /** Starts a run: {@code 503} while the kill switch is engaged. */
    public UUID createRun(String requirement, String actor, RunBudgets overrides) {
        if (killSwitch.engaged()) {
            throw new UnavailableException("the kill switch is engaged: new runs are refused");
        }
        if (requirement == null || requirement.isBlank()) {
            throw new BadRequestException("requirement must not be blank");
        }
        RunBudgets configured = new RunBudgets(props.budgets().maxWallTime(), props.budgets().maxAgentCalls(),
                props.budgets().maxRetries(), props.budgets().maxReplans());
        RunBudgets budgets = overrides == null ? configured : overrides.capTo(configured);
        UUID id = UUID.randomUUID();
        tx.execute(status -> {
            Instant now = clock.instant();
            WorkflowDefinition wf = workflows.current();
            WorkflowRun run = new WorkflowRun(id, requirement.strip(), workflows.currentId(), wf.name(), wf.version(),
                    props.target().baseRef(), branch(id, requirement), budgets, now);
            runs.saveAndFlush(run);
            ObjectNode payload = Json.object()
                    .put("workflow", wf.name()).put("workflowVersion", wf.version()).put("workflowSha256", wf.sha256())
                    .put("baseRef", run.baseRef).put("branch", run.branch)
                    .put("maxWallTimeMs", run.maxWallTimeMs).put("maxAgentCalls", run.maxAgentCalls)
                    .put("maxRetries", run.maxRetries).put("maxReplans", run.maxReplans);
            auditLog.append(id, actor, "RUN_CREATED", null, null, null, payload);
            ArtifactRef req = artifacts.create(id, "requirement", Json.object().put("text", run.requirement),
                    ArtifactProducer.actor(actor));
            auditLog.append(id, actor, "ARTIFACT_CREATED", null, null, null, artifactPayload(req));
            for (String stageId : wf.topologicalOrder()) {
                executions.save(new StageExecution(id, stageId, 1, now));
            }
            return null;
        });
        publisher.publishEvent(RunEvent.of(id, RunEvent.Type.RUN_STARTED, null, null));
        advance(id);
        return id;
    }

    /** Recomputes readiness and dispatches what can run. */
    public void advance(UUID runId) {
        withLock(runId, s -> {
            advanceLocked(s);
            return null;
        });
    }

    /** Periodic work for every live run: attempt and human-wait timeouts, budgets, backoff expiry, unfinished rollbacks. */
    public void tick() {
        for (WorkflowRun run : runs.findByStateNotIn(TERMINAL)) {
            try {
                tick(run.id);
            } catch (RuntimeException e) {
                log.error("tick of run {} failed", run.id, e);
            }
        }
    }

    public void tick(UUID runId) {
        withLock(runId, s -> {
            if (TERMINAL.contains(s.run.state)) {
                return null;
            }
            if (s.run.pendingOutcome != null) {
                s.after.add(() -> finishTermination(runId));
                return null;
            }
            for (StageExecution e : List.copyOf(s.current.values())) {
                StageDefinition def = s.def(e);
                if (e.state == StageState.RUNNING) {
                    for (StageAttempt a : attempts.findByStageExecutionIdOrderByAttemptAsc(e.id)) {
                        if (a.outcome == AttemptOutcome.RUNNING && !a.startedAt.plus(def.timeout()).isAfter(s.now)) {
                            a.outcome = AttemptOutcome.FAILED;
                            a.failureReason = "timed out after " + def.timeout();
                            a.finishedAt = s.now;
                            audit(s, Actors.SYSTEM, "ATTEMPT_TIMED_OUT", e, a.attempt, Json.object().put("timeout", def.timeout().toString()));
                            long attemptId = a.id;
                            s.after.add(() -> scheduler.cancel(attemptId));
                            handleFailure(s, e, null, a.failureReason, true, false);
                        }
                    }
                } else if (e.state == StageState.AWAITING_APPROVAL && e.awaitingSince != null
                        && !e.awaitingSince.plus(def.timeout()).isAfter(s.now)) {
                    terminate(s, RunState.HALTED, "human wait timed out at " + e.stageId + " after " + def.timeout());
                    return null;
                }
            }
            advanceLocked(s);
            return null;
        });
    }

    /** Safe-stop one run (§9): cancel agents and checkpoints, roll back, HALTED. */
    public void stop(UUID runId, String actor, String reason) {
        withLock(runId, s -> {
            if (TERMINAL.contains(s.run.state) || s.run.pendingOutcome != null) {
                throw new ConflictException("run " + runId + " is already " + (s.run.pendingOutcome != null
                        ? "stopping (" + s.run.pendingOutcome + ")" : s.run.state));
            }
            String why = "stopped by " + actor + (reason == null || reason.isBlank() ? "" : ": " + reason);
            decisions.record(runId, DecisionType.STOP, actor, why, reason, null, null, List.of(), List.of());
            terminate(s, RunState.HALTED, why);
            return null;
        });
    }

    /** Engaging halts every live run; while engaged, new runs are refused. */
    public void setKillSwitch(boolean engaged, String actor) {
        killSwitch.set(engaged);
        if (!engaged) {
            return;
        }
        for (WorkflowRun run : runs.findByStateNotIn(TERMINAL)) {
            withLock(run.id, s -> {
                if (!TERMINAL.contains(s.run.state) && s.run.pendingOutcome == null) {
                    decisions.record(s.id(), DecisionType.STOP, actor, "kill switch engaged", null, null, null, List.of(), List.of());
                    terminate(s, RunState.HALTED, "kill switch engaged by " + actor);
                }
                return null;
            });
        }
    }

    public boolean killSwitchEngaged() {
        return killSwitch.engaged();
    }

    /**
     * After a restart nothing is running, so attempts still marked RUNNING are closed as failed
     * ({@code interrupted}) and go through the normal retry policy; waiting stages keep waiting; unfinished
     * rollbacks are completed (compensations are idempotent).
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        for (WorkflowRun run : runs.findByStateNotIn(TERMINAL)) {
            try {
                withLock(run.id, s -> {
                    if (s.run.pendingOutcome != null) {
                        s.after.add(() -> finishTermination(s.id()));
                        return null;
                    }
                    for (StageExecution e : List.copyOf(s.current.values())) {
                        if (e.state != StageState.RUNNING) {
                            continue;
                        }
                        for (StageAttempt a : attempts.findByStageExecutionIdOrderByAttemptAsc(e.id)) {
                            if (a.outcome == AttemptOutcome.RUNNING) {
                                a.outcome = AttemptOutcome.FAILED;
                                a.failureReason = "interrupted: the orchestrator restarted";
                                a.finishedAt = s.now;
                                audit(s, Actors.SYSTEM, "ATTEMPT_INTERRUPTED", e, a.attempt, Json.object());
                                handleFailure(s, e, null, a.failureReason, true, false);
                            }
                        }
                    }
                    advanceLocked(s);
                    return null;
                });
                log.info("recovered run {}", run.id);
            } catch (RuntimeException e) {
                log.error("recovery of run {} failed", run.id, e);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ checkpoints

    /**
     * Runs {@code body} against a stage that is waiting for a human, under the run lock (so approval records and
     * engine transitions commit together). {@code 409} if the run is finished or the stage isn't waiting.
     *
     * @param stageId null to pick the stage waiting for clarification answers
     */
    public <T> T withCheckpoint(UUID runId, String stageId, AwaitingKind kind, Function<Checkpoint, T> body) {
        return withLock(runId, s -> {
            if (TERMINAL.contains(s.run.state) || s.run.pendingOutcome != null) {
                throw new ConflictException("run " + runId + " is " + (s.run.pendingOutcome != null ? "stopping" : s.run.state));
            }
            StageExecution e;
            if (stageId == null) {
                e = s.current.values().stream()
                        .filter(x -> x.state == StageState.AWAITING_APPROVAL && x.awaitingKind == AwaitingKind.CLARIFICATION)
                        .findFirst()
                        .orElseThrow(() -> new ConflictException("run " + runId + " has no open clarification questions"));
            } else {
                if (s.wf.find(stageId).isEmpty()) {
                    throw new NotFoundException("stage " + stageId + " not found in workflow " + s.wf.name());
                }
                e = s.current.get(stageId);
                if (e.state != StageState.AWAITING_APPROVAL) {
                    throw new ConflictException("stage " + stageId + " (generation " + e.generation + ") is " + e.state
                            + ", not awaiting a human decision");
                }
            }
            if (e.awaitingKind != kind) {
                throw new ConflictException("stage " + e.stageId + " awaits " + e.awaitingKind + ", not " + kind
                        + (e.awaitingKind == AwaitingKind.CLARIFICATION ? "; answer via POST …/clarifications" : ""));
            }
            return body.apply(new Checkpoint(s, e));
        });
    }

    /** A stage waiting for a human, as seen inside {@link #withCheckpoint}. */
    public final class Checkpoint {
        private final Session s;
        private final StageExecution e;

        private Checkpoint(Session s, StageExecution e) {
            this.s = s;
            this.e = e;
        }

        public UUID runId() {
            return s.id();
        }

        public String stageId() {
            return e.stageId;
        }

        public int generation() {
            return e.generation;
        }

        public AwaitingKind kind() {
            return e.awaitingKind;
        }

        public List<Long> shownArtifactIds() {
            return shownIds(e);
        }

        /** Shown versions that a newer version of the same key has since replaced. */
        public List<String> staleArtifacts() {
            List<String> stale = new ArrayList<>();
            for (ArtifactRef shown : artifacts.findAll(shownIds(e))) {
                artifacts.latest(s.id(), shown.key()).filter(latest -> latest.id() != shown.id())
                        .ifPresent(latest -> stale.add(shown.label() + " (now " + latest.label() + ")"));
            }
            return stale;
        }

        public void approve(String actor, String comment) {
            closeCheckpoint(s, e, actor);
            decisions.record(s.id(), DecisionType.APPROVAL, actor, "approved " + e.stageId, comment, e.stageId,
                    e.generation, shownIds(e), List.of());
            audit(s, actor, "APPROVED", e, null, Json.object().put("comment", comment).set("shownArtifactIds",
                    Json.valueToTree(shownIds(e))));
            stage(s, e, StageState.SUCCEEDED, "approved by " + actor);
            if (s.wf.dependents(e.stageId).isEmpty()) {
                markPullRequestReady(s);
            }
            advanceLocked(s);
        }

        public void rejectAndReplan(String actor, String feedback) {
            StageDefinition def = s.def(e);
            if (def.reworkTarget() == null) {
                throw new ConflictException("stage " + e.stageId + " has no reworkTarget; reject with mode abort");
            }
            closeCheckpoint(s, e, actor);
            ArtifactRef fb = artifacts.create(s.id(), def.feedbackArtifact(), Json.object()
                    .put("feedback", feedback).put("stageId", e.stageId).put("generation", e.generation)
                    .put("actor", actor), ArtifactProducer.actor(actor));
            audit(s, actor, "ARTIFACT_CREATED", e, null, artifactPayload(fb));
            decisions.record(s.id(), DecisionType.REJECTION, actor, "rejected " + e.stageId + " with feedback", feedback,
                    e.stageId, e.generation, shownIds(e), List.of(fb.id()));
            audit(s, actor, "REJECTED", e, null, Json.object().put("mode", "replan").put("feedback", feedback));
            if (s.run.replansUsed >= s.run.maxReplans) {
                terminate(s, RunState.HALTED, "budget exceeded: max-replans (" + s.run.maxReplans + ")");
                return;
            }
            replan(s, def.reworkTarget(), fb.id(), "rejected at " + e.stageId + " by " + actor, actor);
            advanceLocked(s);
        }

        public void rejectAndAbort(String actor, String feedback) {
            closeCheckpoint(s, e, actor);
            decisions.record(s.id(), DecisionType.REJECTION, actor, "rejected " + e.stageId + " with abort", feedback,
                    e.stageId, e.generation, shownIds(e), List.of());
            audit(s, actor, "REJECTED", e, null, Json.object().put("mode", "abort").put("feedback", feedback));
            terminate(s, RunState.ROLLED_BACK, "rejected with abort at " + e.stageId + " by " + actor);
        }

        /** Stores the answers as a new {@code clarifications} version and re-plans from the asking stage. */
        public void answer(String actor, JsonNode answers) {
            closeCheckpoint(s, e, actor);
            ObjectNode content = Json.object();
            content.set("answers", answers);
            artifacts.latest(s.id(), "ambiguity-report").ifPresent(r -> content.set("questions", r.content().path("openQuestions")));
            ArtifactRef clar = artifacts.create(s.id(), "clarifications", content, ArtifactProducer.actor(actor));
            audit(s, actor, "ARTIFACT_CREATED", e, null, artifactPayload(clar));
            decisions.record(s.id(), DecisionType.CLARIFICATION, actor, "answered clarification questions", null,
                    e.stageId, e.generation, shownIds(e), List.of(clar.id()));
            if (s.run.replansUsed >= s.run.maxReplans) {
                terminate(s, RunState.HALTED, "budget exceeded: max-replans (" + s.run.maxReplans + ")");
                return;
            }
            replan(s, e.stageId, clar.id(), "clarifications answered by " + actor, actor);
            advanceLocked(s);
        }
    }

    // ------------------------------------------------------------------------------------------------ scheduling

    private void advanceLocked(Session s) {
        if (TERMINAL.contains(s.run.state) || s.run.pendingOutcome != null) {
            return;
        }
        if (killSwitch.engaged()) {
            terminate(s, RunState.HALTED, "kill switch engaged");
            return;
        }
        if (activeTime(s).toMillis() > s.run.maxWallTimeMs) {
            terminate(s, RunState.HALTED, "budget exceeded: max-wall-time (" + Duration.ofMillis(s.run.maxWallTimeMs) + ")");
            return;
        }
        if (s.run.state == RunState.CREATED) {
            moveRun(s, RunState.RUNNING, "picked up by the scheduler");
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String id : s.wf.topologicalOrder()) {
                StageExecution e = s.current.get(id);
                StageDefinition def = s.wf.stage(id);
                if (e.state != StageState.PENDING || !def.dependsOn().stream().allMatch(d -> s.current.get(d).state.done())) {
                    continue;
                }
                if (!def.hasAgent() && !approvalRequired(s, def, false)) {
                    stage(s, e, StageState.SKIPPED, "approval not required");
                    List<Long> inputs = contextArtifacts(s.id(), s.wf, id).values().stream()
                            .filter(a -> a.key().equals("impact-report")).map(ArtifactRef::id).toList();
                    decisions.record(s.id(), DecisionType.AUTO_SKIP, Actors.SYSTEM, id + " skipped: not high impact",
                            "requiresApproval " + def.requiresApproval() + " and the impact report flags nothing",
                            id, e.generation, inputs, List.of());
                } else {
                    stage(s, e, StageState.READY, "dependencies satisfied");
                }
                changed = true;
            }
        }
        dispatch(s);
        deriveRunState(s);
    }

    private void dispatch(Session s) {
        for (String id : s.wf.topologicalOrder()) {
            StageExecution e = s.current.get(id);
            if (e.state != StageState.READY || (e.notBefore != null && e.notBefore.isAfter(s.now))) {
                continue;
            }
            StageDefinition def = s.wf.stage(id);
            String agent = e.useFallback ? def.fallbackAgent() : def.agent();
            boolean modelCall = AgentRegistry.isModelAgent(agent);
            if (modelCall && s.run.agentCallsUsed >= s.run.maxAgentCalls) {
                terminate(s, RunState.HALTED, "budget exceeded: max-agent-calls (" + s.run.maxAgentCalls + ")");
                return;
            }
            if (!scheduler.tryAcquire()) {
                return; // backpressure: stays READY until a slot frees up
            }
            s.permits++;
            int number = attempts.findByStageExecutionIdOrderByAttemptAsc(e.id).size() + 1;
            StageAttempt a = attempts.save(new StageAttempt(e, number, agent, e.useFallback, s.now));
            if (modelCall) {
                s.run.agentCallsUsed++;
            }
            e.notBefore = null;
            stage(s, e, StageState.RUNNING, "attempt " + number + " dispatched");
            audit(s, Actors.SYSTEM, "ATTEMPT_STARTED", e, number, Json.object().put("agent", agent).put("fallback", e.useFallback));
            long attemptId = a.id;
            s.after.add(() -> scheduler.submit(attemptId, () -> work(attemptId), r -> {
                if (r != null) {
                    complete(attemptId, r);
                }
            }));
        }
    }

    private void deriveRunState(Session s) {
        if (s.run.pendingOutcome != null || TERMINAL.contains(s.run.state)) {
            return;
        }
        Collection<StageExecution> all = s.current.values();
        RunState target;
        if (all.stream().anyMatch(e -> e.state == StageState.RUNNING || e.state == StageState.READY)) {
            target = RunState.RUNNING;
        } else if (all.stream().anyMatch(e -> e.state == StageState.AWAITING_APPROVAL && e.awaitingKind == AwaitingKind.CLARIFICATION)) {
            target = RunState.AWAITING_CLARIFICATION;
        } else if (all.stream().anyMatch(e -> e.state == StageState.AWAITING_APPROVAL)) {
            target = RunState.AWAITING_APPROVAL;
        } else if (all.stream().allMatch(e -> e.state.done())) {
            target = RunState.SUCCEEDED;
        } else {
            target = RunState.RUNNING;
        }
        moveRun(s, target, "derived from stage states");
    }

    // ------------------------------------------------------------------------------------------------ attempts

    private AttemptResult work(long attemptId) {
        Optional<AttemptRunner.Prepared> prepared;
        try {
            prepared = prepare(attemptId);
        } catch (RuntimeException e) {
            log.error("preparing attempt {} failed", attemptId, e);
            return AttemptResult.crashed(e);
        }
        if (prepared.isEmpty()) {
            return null;
        }
        try {
            return attemptRunner.run(prepared.get());
        } catch (InterruptedException e) {
            return null; // whoever cancelled the attempt has already recorded its outcome
        } catch (RuntimeException e) {
            log.warn("attempt {} crashed", attemptId, e);
            return AttemptResult.crashed(e);
        }
    }

    private Optional<AttemptRunner.Prepared> prepare(long attemptId) {
        return tx.execute(status -> {
            StageAttempt a = attempts.findById(attemptId).orElseThrow();
            if (a.outcome != AttemptOutcome.RUNNING) {
                return Optional.empty();
            }
            WorkflowRun run = runs.findById(a.runId).orElseThrow();
            WorkflowDefinition wf = workflows.pinned(run.workflowDefinitionId);
            StageDefinition def = wf.stage(a.stageId);
            StageExecution e = executions.findById(a.stageExecutionId).orElseThrow();
            Map<String, ArtifactRef> context = contextArtifacts(run.id, wf, def.id());
            Map<String, String> states = new LinkedHashMap<>();
            executions.findByRunIdOrderByIdAsc(run.id).stream().filter(x -> x.state != StageState.INVALIDATED)
                    .forEach(x -> states.put(x.stageId, x.state.name()));
            WorkspaceHandle handle = def.writes()
                    ? workspace.open(run.id, def.id(), e.generation, a.attempt, baseRefFor(wf, run, context))
                    : null;
            Duration wallLeft = Duration.ofMillis(run.maxWallTimeMs).minus(activeTime(run, clock.instant()));
            Budget budget = new Budget(run.maxAgentCalls - run.agentCallsUsed, run.maxRetries - run.retriesUsed,
                    run.maxReplans - run.replansUsed, wallLeft);
            StageContext ctx = new StageContext(run.id, run.requirement, def, e.generation, a.attempt, a.agent,
                    a.fallback, context, feedback(run.id, e, a), handle, budget, run.baseRef, run.branch,
                    auditLog.anchor(run.id).hash());
            return Optional.of(new AttemptRunner.Prepared(ctx, states));
        });
    }

    private void complete(long attemptId, AttemptResult r) {
        UUID runId = tx.execute(status -> attempts.findById(attemptId).orElseThrow().runId);
        withLock(runId, s -> {
            StageAttempt a = attempts.findById(attemptId).orElseThrow();
            StageExecution e = s.current.get(a.stageId);
            if (a.outcome != AttemptOutcome.RUNNING || e == null || !e.id.equals(a.stageExecutionId)) {
                audit(s, Actors.SYSTEM, "LATE_RESULT_DISCARDED", a.stageId, a.generation, a.attempt,
                        Json.object().put("outcome", a.outcome.name()));
                return null;
            }
            StageDefinition def = s.def(e);
            List<Long> inputs = contextArtifacts(s.id(), s.wf, def.id()).values().stream().map(ArtifactRef::id).toList();
            for (AttemptResult.GateRecord g : r.gates()) {
                audit(s, Actors.SYSTEM, "GATE_RESULT", e, a.attempt, Json.object().put("gate", g.gate())
                        .put("phase", g.phase()).put("passed", g.passed()).put("hard", g.hard())
                        .set("findings", Json.valueToTree(g.findings())));
            }
            a.model = r.usage().model();
            a.inputTokens = r.usage().inputTokens();
            a.outputTokens = r.usage().outputTokens();
            a.promptSha256 = r.usage().promptSha256();
            a.costUsd = r.usage().costUsd();
            a.agentDurationMs = r.usage().durationMs();
            a.numTurns = r.usage().numTurns();
            if (AgentRegistry.isModelAgent(a.agent)) {
                audit(s, Actors.agent(a.agent), "AGENT_CALL", e, a.attempt, Json.object().put("agent", a.agent)
                        .put("model", a.model).put("promptSha256", a.promptSha256).put("inputTokens", a.inputTokens)
                        .put("outputTokens", a.outputTokens).put("costUsd", a.costUsd).put("numTurns", a.numTurns)
                        .put("agentDurationMs", a.agentDurationMs).put("outcome", r.status().name())
                        .put("durationMs", Duration.between(a.startedAt, s.now).toMillis()));
                s.events.add(new RunEvent(s.id(), RunEvent.Type.AGENT_CALL, a.stageId, r.status().name(),
                        Duration.between(a.startedAt, s.now), a.agent, a.inputTokens + a.outputTokens));
            }
            List<Long> outputs = new ArrayList<>();
            for (ProducedArtifact p : r.produced()) {
                ArtifactRef ref = artifacts.create(s.id(), p.key(), p.content(),
                        new ArtifactProducer(def.id(), e.generation, a.id, Actors.agent(a.agent)));
                outputs.add(ref.id());
                audit(s, Actors.agent(a.agent), "ARTIFACT_CREATED", e, a.attempt, artifactPayload(ref));
                if (ref.key().equals("impact-report") && r.status() != AttemptResult.Status.FAILED) {
                    decisions.record(s.id(), DecisionType.HIGH_IMPACT_CLASSIFICATION, Actors.agent(a.agent),
                            "high impact: " + highImpact(ref.content()), ref.content().path("rationale").asText(null),
                            def.id(), e.generation, inputs, List.of(ref.id()));
                }
            }
            a.findings = Json.write(r.findings());
            a.finishedAt = s.now;
            s.events.add(new RunEvent(s.id(), RunEvent.Type.STAGE_ATTEMPT_FINISHED, a.stageId,
                    r.status() == AttemptResult.Status.FAILED ? "failed" : "succeeded",
                    Duration.between(a.startedAt, s.now), a.agent, 0));
            if (r.status() == AttemptResult.Status.FAILED) {
                a.outcome = AttemptOutcome.FAILED;
                a.failureReason = r.failureReason();
                a.hardFailure = r.hard();
                audit(s, Actors.SYSTEM, "ATTEMPT_FAILED", e, a.attempt, Json.object().put("reason", r.failureReason())
                        .put("hard", r.hard()).put("retryable", r.retryable()).set("findings", Json.valueToTree(r.findings())));
                if (r.hard()) {
                    decisions.record(s.id(), DecisionType.POLICY_VIOLATION, Actors.SYSTEM,
                            "hard policy violation at " + def.id(), r.findings().toString(), def.id(), e.generation,
                            inputs, outputs);
                }
                handleFailure(s, e, outputs.isEmpty() ? null : outputs.get(0), r.failureReason(), r.retryable(), r.hard());
            } else {
                a.outcome = r.status() == AttemptResult.Status.NEEDS_HUMAN ? AttemptOutcome.NEEDS_HUMAN : AttemptOutcome.SUCCEEDED;
                audit(s, Actors.SYSTEM, "ATTEMPT_SUCCEEDED", e, a.attempt, Json.object().put("outcome", a.outcome.name()));
                if (r.decisions().isEmpty() && !outputs.isEmpty()) {
                    decisions.record(s.id(), DecisionType.STAGE_OUTPUT, Actors.agent(a.agent),
                            def.id() + " produced " + r.produced().stream().map(ProducedArtifact::key).toList(), null,
                            def.id(), e.generation, inputs, outputs);
                }
                for (ProducedDecision d : r.decisions()) {
                    decisions.record(s.id(), d.type(), Actors.agent(a.agent), d.summary(), d.rationale(), def.id(),
                            e.generation, inputs, outputs);
                }
                List<Long> shown = new ArrayList<>(inputs);
                shown.addAll(outputs);
                if (r.status() == AttemptResult.Status.NEEDS_HUMAN) {
                    openCheckpoint(s, e, AwaitingKind.CLARIFICATION, shown);
                } else if (approvalRequired(s, def, r.highImpact())) {
                    if (r.highImpact()) {
                        decisions.record(s.id(), DecisionType.HIGH_IMPACT_CLASSIFICATION, Actors.agent(a.agent),
                                def.id() + " needs approval", r.highImpactReason(), def.id(), e.generation, outputs, List.of());
                    }
                    openCheckpoint(s, e, AwaitingKind.APPROVAL, shown);
                } else {
                    stage(s, e, StageState.SUCCEEDED, "exit gates passed");
                }
            }
            advanceLocked(s);
            return null;
        });
    }

    // ------------------------------------------------------------------------------------------------ failures

    /** §8: retry with backoff → fallback once → re-plan from upstream → fail the run (with rollback). */
    private void handleFailure(Session s, StageExecution e, Long triggerArtifactId, String reason, boolean retryable, boolean hard) {
        StageDefinition def = s.def(e);
        List<StageAttempt> history = attempts.findByStageExecutionIdOrderByAttemptAsc(e.id);
        int primary = (int) history.stream().filter(x -> !x.fallback).count();
        boolean fallbackUsed = history.stream().anyMatch(x -> x.fallback);
        FailurePolicy.Action action = FailurePolicy.decide(new FailurePolicy.Facts(def, primary, fallbackUsed, hard,
                retryable, s.run.retriesUsed, s.run.maxRetries, s.run.replansUsed, s.run.maxReplans));
        switch (action) {
            case RETRY -> {
                s.run.retriesUsed++;
                Duration delay = Backoff.delay(def.retry(), primary, props.scheduler().backoffJitter(), random.nextDouble());
                e.notBefore = s.now.plus(delay);
                stage(s, e, StageState.READY, "retry " + (primary + 1) + "/" + def.retry().maxAttempts() + " after " + delay);
                decisions.record(s.id(), DecisionType.RETRY, Actors.SYSTEM, "retry " + def.id() + " in " + delay, reason,
                        def.id(), e.generation, List.of(), List.of());
                s.event(RunEvent.Type.RETRY, def.id(), null);
            }
            case FALLBACK -> {
                e.useFallback = true;
                e.notBefore = s.now;
                stage(s, e, StageState.READY, "fallback to " + def.fallbackAgent());
                decisions.record(s.id(), DecisionType.FALLBACK, Actors.SYSTEM, def.id() + ": falling back to "
                        + def.fallbackAgent(), reason, def.id(), e.generation, List.of(), List.of());
                s.event(RunEvent.Type.FALLBACK, def.id(), null);
            }
            case REPLAN -> {
                Long trigger = triggerArtifactId;
                if (trigger == null) {
                    ArtifactRef report = artifacts.create(s.id(), def.id() + "-failure-report",
                            Json.object().put("stageId", def.id()).put("generation", e.generation).put("reason", reason),
                            ArtifactProducer.actor(Actors.SYSTEM));
                    trigger = report.id();
                }
                replan(s, def.replanFrom(), trigger, def.id() + " failed: " + reason, Actors.SYSTEM);
            }
            case RETRY_BUDGET_EXHAUSTED -> {
                stage(s, e, StageState.FAILED, reason);
                terminate(s, RunState.HALTED, "budget exceeded: max-retries (" + s.run.maxRetries + ")");
            }
            case FAIL -> {
                stage(s, e, StageState.FAILED, reason);
                terminate(s, RunState.FAILED, def.id() + " failed" + (hard ? " (hard policy violation)" : "") + ": " + reason);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ re-planning

    /**
     * §7: invalidate {@code root} and its descendants (reverse topological order: cancel running agents,
     * compensate side effects), then create the next generation of each in PENDING. History is kept.
     */
    private void replan(Session s, String root, long triggerArtifactId, String reason, String actor) {
        s.run.replansUsed++;
        List<String> affected = s.wf.descendantsInclusive(root);
        List<String> reversed = new ArrayList<>(affected);
        java.util.Collections.reverse(reversed);
        Map<String, Integer> generations = new LinkedHashMap<>();
        for (String id : reversed) {
            StageExecution e = s.current.get(id);
            StageDefinition def = s.wf.stage(id);
            cancelRunningAttempts(s, e, "invalidated by re-plan");
            boolean started = !attempts.findByStageExecutionIdOrderByAttemptAsc(e.id).isEmpty();
            if (started && def.hasRollback()) {
                String stageId = e.stageId;
                int generation = e.generation;
                s.after.add(() -> compensate(s.id(), stageId, generation, def.rollback()));
            }
            if (e.state == StageState.AWAITING_APPROVAL) {
                closeCheckpointQuietly(s, e);
            }
            stage(s, e, StageState.INVALIDATED, reason);
        }
        em.flush(); // the old generations must be INVALIDATED before the partial unique index sees the new ones
        for (String id : affected) {
            StageExecution old = s.current.get(id);
            StageExecution next = new StageExecution(s.id(), id, old.generation + 1, s.now);
            if (id.equals(root)) {
                next.replanTriggerArtifactId = triggerArtifactId;
            }
            executions.save(next);
            s.current.put(id, next);
            generations.put(id, next.generation);
        }
        decisions.record(s.id(), DecisionType.REPLAN, actor, "re-plan from " + root + ": " + generations, reason, root,
                generations.get(root), List.of(triggerArtifactId), List.of());
        auditLog.append(s.id(), actor, "REPLANNED", root, generations.get(root), null, Json.object()
                .put("root", root).put("reason", reason).put("triggerArtifactId", triggerArtifactId)
                .set("generations", Json.valueToTree(generations)));
        s.event(RunEvent.Type.REPLAN, root, null);
    }

    // ------------------------------------------------------------------------------------------------ termination

    /**
     * Starts terminating the run (§8, §9): stop dispatching, cancel running attempts and open checkpoints, then
     * (after commit) run compensations in reverse topological order and set {@code outcome}.
     */
    private void terminate(Session s, RunState outcome, String reason) {
        if (s.run.pendingOutcome != null || TERMINAL.contains(s.run.state)) {
            return;
        }
        s.run.pendingOutcome = outcome;
        s.run.stateReason = reason;
        for (StageExecution e : s.current.values()) {
            switch (e.state) {
                case RUNNING -> {
                    cancelRunningAttempts(s, e, reason);
                    stage(s, e, StageState.FAILED, "cancelled: " + reason);
                }
                case AWAITING_APPROVAL -> {
                    closeCheckpointQuietly(s, e);
                    stage(s, e, StageState.FAILED, "checkpoint cancelled: " + reason);
                }
                case READY -> stage(s, e, StageState.FAILED, "cancelled: " + reason);
                default -> { }
            }
        }
        auditLog.append(s.id(), Actors.SYSTEM, "TERMINATION_STARTED", null, null, null,
                Json.object().put("outcome", outcome.name()).put("reason", reason));
        UUID runId = s.id();
        s.after.add(() -> finishTermination(runId));
    }

    /** Runs outstanding compensations (idempotent; safe to repeat after a crash) and finishes the run. */
    void finishTermination(UUID runId) {
        if (!terminating.add(runId)) {
            return;
        }
        try {
            record Step(String stageId, int generation, String action) {}
            List<Step> plan = withLock(runId, s -> {
                List<Step> steps = new ArrayList<>();
                if (TERMINAL.contains(s.run.state)) {
                    return steps;
                }
                for (String id : s.wf.reverseTopologicalOrder()) {
                    StageExecution e = s.current.get(id);
                    StageDefinition def = s.wf.stage(id);
                    boolean started = !attempts.findByStageExecutionIdOrderByAttemptAsc(e.id).isEmpty();
                    if (started && def.hasRollback() && !e.compensated) {
                        steps.add(new Step(id, e.generation, def.rollback()));
                    }
                }
                return steps;
            });
            for (Step step : plan) {
                compensate(runId, step.stageId(), step.generation(), step.action());
            }
            withLock(runId, s -> {
                if (TERMINAL.contains(s.run.state) || s.run.pendingOutcome == null) {
                    return null;
                }
                for (String id : s.wf.reverseTopologicalOrder()) {
                    StageExecution e = s.current.get(id);
                    if (e.state == StageState.SUCCEEDED || e.state == StageState.FAILED) {
                        stage(s, e, StageState.ROLLED_BACK, "rollback complete");
                    }
                }
                RunState outcome = s.run.pendingOutcome;
                moveRun(s, outcome, s.run.stateReason);
                s.run.pendingOutcome = null;
                return null;
            });
        } finally {
            terminating.remove(runId);
        }
    }

    /** One compensation, retried up to 3 times; persistent failure sets {@code cleanupRequired}. Audited either way. */
    private void compensate(UUID runId, String stageId, int generation, String action) {
        String error = null;
        int tries = 0;
        while (tries < COMPENSATION_TRIES) {
            tries++;
            try {
                workspace.compensate(runId, stageId, generation, action);
                error = null;
                break;
            } catch (RuntimeException e) {
                error = e.getMessage();
                log.warn("compensation {} of {} gen {} failed (try {})", action, stageId, generation, tries, e);
            }
        }
        boolean ok = error == null;
        String failure = error;
        int usedTries = tries;
        withLock(runId, s -> {
            executions.findByRunIdOrderByIdAsc(runId).stream()
                    .filter(e -> e.stageId.equals(stageId) && e.generation == generation)
                    .forEach(e -> e.compensated = true);
            if (!ok) {
                s.run.cleanupRequired = true;
            }
            decisions.record(runId, DecisionType.ROLLBACK, Actors.SYSTEM, action + " for " + stageId + " gen " + generation
                    + (ok ? "" : " FAILED"), failure, stageId, generation, List.of(), List.of());
            auditLog.append(runId, Actors.SYSTEM, "COMPENSATION", stageId, generation, null, Json.object()
                    .put("action", action).put("ok", ok).put("tries", usedTries).put("error", failure));
            s.event(RunEvent.Type.ROLLBACK, stageId, ok ? "ok" : "failed");
            return null;
        });
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private void cancelRunningAttempts(Session s, StageExecution e, String reason) {
        for (StageAttempt a : attempts.findByStageExecutionIdOrderByAttemptAsc(e.id)) {
            if (a.outcome == AttemptOutcome.RUNNING) {
                a.outcome = AttemptOutcome.CANCELLED;
                a.failureReason = reason;
                a.finishedAt = s.now;
                audit(s, Actors.SYSTEM, "ATTEMPT_CANCELLED", e, a.attempt, Json.object().put("reason", reason));
                long id = a.id;
                s.after.add(() -> scheduler.cancel(id));
            }
        }
    }

    private void openCheckpoint(Session s, StageExecution e, AwaitingKind kind, List<Long> shown) {
        stage(s, e, StageState.AWAITING_APPROVAL, "waiting for a human: " + kind);
        e.awaitingKind = kind;
        e.awaitingSince = s.now;
        e.shownArtifactIds = Json.write(shown);
        audit(s, Actors.SYSTEM, "CHECKPOINT_OPENED", e, null, Json.object().put("kind", kind.name())
                .set("shownArtifactIds", Json.valueToTree(shown)));
    }

    /** Records the human wait of a checkpoint that a human closed. */
    private void closeCheckpoint(Session s, StageExecution e, String actor) {
        Duration waited = Duration.between(e.awaitingSince, s.now);
        s.events.add(new RunEvent(s.id(), RunEvent.Type.HUMAN_WAIT, e.stageId, e.awaitingKind.name(), waited, actor, 0));
    }

    private void closeCheckpointQuietly(Session s, StageExecution e) {
        if (e.awaitingSince != null) {
            s.events.add(new RunEvent(s.id(), RunEvent.Type.HUMAN_WAIT, e.stageId, e.awaitingKind == null ? null
                    : e.awaitingKind.name(), Duration.between(e.awaitingSince, s.now), null, 0));
        }
    }

    private void markPullRequestReady(Session s) {
        Optional<ArtifactRef> pr = contextArtifacts(s.id(), s.wf, s.wf.topologicalOrder().get(s.wf.stages().size() - 1))
                .values().stream().filter(a -> a.key().equals("pull-request")).findFirst();
        pr.ifPresent(ref -> {
            JsonNode c = ref.content();
            PullRequestInfo info = new PullRequestInfo(c.path("number").asInt(), c.path("url").asText(),
                    c.path("branch").asText(), true);
            UUID runId = s.id();
            s.after.add(() -> {
                workspace.markReadyForReview(runId, info);
                withLock(runId, s2 -> {
                    auditLog.append(runId, Actors.SYSTEM, "PR_MARKED_READY", null, null, null,
                            Json.object().put("number", info.number()).put("url", info.url()));
                    return null;
                });
            });
        });
    }

    private boolean approvalRequired(Session s, StageDefinition def, boolean resultHighImpact) {
        if (def.requiresApproval() == ApprovalMode.ALWAYS) {
            return true;
        }
        if (def.requiresApproval() == ApprovalMode.NEVER) {
            return false;
        }
        if (resultHighImpact) {
            return true;
        }
        return !def.hasAgent() && contextArtifacts(s.id(), s.wf, def.id()).values().stream()
                .filter(a -> a.key().equals("impact-report")).anyMatch(a -> !highImpact(a.content()).isEmpty());
    }

    private static List<String> highImpact(JsonNode impactReport) {
        List<String> flags = new ArrayList<>();
        impactReport.path("highImpact").fields().forEachRemaining(f -> {
            if (f.getValue().asBoolean(false)) {
                flags.add(f.getKey());
            }
        });
        return flags;
    }

    private void stage(Session s, StageExecution e, StageState to, String reason) {
        StageState from = e.state;
        Transitions.check(from, to);
        e.state = to;
        if (EnumSet.of(StageState.SUCCEEDED, StageState.FAILED, StageState.SKIPPED, StageState.INVALIDATED,
                StageState.ROLLED_BACK).contains(to)) {
            e.finishedAt = s.now;
        }
        audit(s, Actors.SYSTEM, "STAGE_TRANSITION", e, null, Json.object().put("from", from.name()).put("to", to.name())
                .put("reason", reason));
    }

    private void moveRun(Session s, RunState to, String reason) {
        RunState from = s.run.state;
        if (from == to) {
            return;
        }
        if (!Transitions.allowed(from, to) && from.awaitingHuman() && Transitions.allowed(RunState.RUNNING, to)) {
            moveRun(s, RunState.RUNNING, "human decision received");
            from = s.run.state;
        }
        Transitions.check(from, to);
        if (from.awaitingHuman() && !to.awaitingHuman() && s.run.waitingSince != null) {
            s.run.humanWaitMs += Duration.between(s.run.waitingSince, s.now).toMillis();
            s.run.waitingSince = null;
        } else if (!from.awaitingHuman() && to.awaitingHuman()) {
            s.run.waitingSince = s.now;
        }
        s.run.state = to;
        if (to.terminal()) {
            s.run.finishedAt = s.now;
            s.run.stateReason = reason;
            s.events.add(new RunEvent(s.id(), RunEvent.Type.RUN_COMPLETED, null, to.name(),
                    Duration.between(s.run.createdAt, s.now), null, 0));
        }
        auditLog.append(s.id(), Actors.SYSTEM, "RUN_TRANSITION", null, null, null,
                Json.object().put("from", from.name()).put("to", to.name()).put("reason", reason));
    }

    private void audit(Session s, String actor, String type, StageExecution e, Integer attempt, JsonNode payload) {
        auditLog.append(s.id(), actor, type, e.stageId, e.generation, attempt, payload);
    }

    private void audit(Session s, String actor, String type, String stageId, Integer generation, Integer attempt, JsonNode payload) {
        auditLog.append(s.id(), actor, type, stageId, generation, attempt, payload);
    }

    private static ObjectNode artifactPayload(ArtifactRef ref) {
        return Json.object().put("artifactId", ref.id()).put("key", ref.key()).put("version", ref.version())
                .put("sha256", ref.sha256());
    }

    private static List<Long> shownIds(StageExecution e) {
        List<Long> ids = new ArrayList<>();
        if (e.shownArtifactIds != null) {
            Json.parse(e.shownArtifactIds).forEach(n -> ids.add(n.asLong()));
        }
        return ids;
    }

    /**
     * The latest valid version of every artifact made by humans/the system or by {@code stageId}'s ancestors. Valid:
     * produced by an attempt that succeeded (or asked a human) in a generation that wasn't invalidated.
     */
    Map<String, ArtifactRef> contextArtifacts(UUID runId, WorkflowDefinition wf, String stageId) {
        Set<Long> live = new java.util.HashSet<>();
        executions.findByRunIdOrderByIdAsc(runId).stream().filter(x -> x.state != StageState.INVALIDATED)
                .forEach(x -> live.add(x.id));
        Set<Long> valid = new java.util.HashSet<>();
        attempts.findByRunIdOrderByIdAsc(runId).stream()
                .filter(a -> live.contains(a.stageExecutionId))
                .filter(a -> a.outcome == AttemptOutcome.SUCCEEDED || a.outcome == AttemptOutcome.NEEDS_HUMAN)
                .forEach(a -> valid.add(a.id));
        Set<String> ancestors = wf.ancestors(stageId);
        Map<String, ArtifactRef> out = new LinkedHashMap<>();
        artifacts.latestValid(runId, valid).forEach((key, ref) -> {
            if (ref.producedByStage() == null || ancestors.contains(ref.producedByStage())) {
                out.put(key, ref);
            }
        });
        return out;
    }

    /** Writing stages start from the most downstream commit among their inputs, else the run baseline. */
    private static String baseRefFor(WorkflowDefinition wf, WorkflowRun run, Map<String, ArtifactRef> context) {
        List<String> order = wf.topologicalOrder();
        return context.values().stream()
                .filter(a -> (a.key().endsWith("-change-set") || a.key().equals("merge-result"))
                        && a.content().hasNonNull("commit") && a.producedByStage() != null)
                .max(java.util.Comparator.comparingInt(a -> order.indexOf(a.producedByStage())))
                .map(a -> a.content().path("commit").asText())
                .orElse(run.baseRef);
    }

    /** Re-plan triggers of every generation of the stage, plus earlier failed attempts of this generation. */
    private List<Feedback> feedback(UUID runId, StageExecution e, StageAttempt current) {
        List<Feedback> out = new ArrayList<>();
        for (StageExecution gen : executions.findByRunIdOrderByIdAsc(runId)) {
            if (gen.stageId.equals(e.stageId) && gen.replanTriggerArtifactId != null) {
                artifacts.find(gen.replanTriggerArtifactId).ifPresent(a -> out.add(new Feedback(a.label(),
                        "re-plan trigger for generation " + gen.generation, a.content())));
            }
        }
        for (StageAttempt a : attempts.findByStageExecutionIdOrderByAttemptAsc(e.id)) {
            if (a.attempt < current.attempt && a.outcome == AttemptOutcome.FAILED) {
                out.add(new Feedback("attempt " + a.attempt, a.failureReason,
                        a.findings == null ? Json.array() : Json.parse(a.findings)));
            }
        }
        return out;
    }

    private Duration activeTime(Session s) {
        return activeTime(s.run, s.now);
    }

    private static Duration activeTime(WorkflowRun run, Instant now) {
        Duration total = Duration.between(run.createdAt, now).minusMillis(run.humanWaitMs);
        if (run.waitingSince != null) {
            total = total.minus(Duration.between(run.waitingSince, now));
        }
        return total;
    }

    private String branch(UUID id, String requirement) {
        String slug = String.join("-", java.util.Arrays.stream(requirement.toLowerCase().replaceAll("[^a-z0-9 ]", " ")
                .strip().split("\\s+")).limit(5).toList());
        return props.target().branchPrefix() + id.toString().substring(0, 8) + (slug.isEmpty() ? "" : "-" + slug);
    }
}
