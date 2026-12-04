package com.jyothi.orchestrator.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.ApiErrors.BadRequestException;
import com.jyothi.orchestrator.common.ApiErrors.ConflictException;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.AwaitingKind;
import com.jyothi.orchestrator.run.RunEngine;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Human checkpoints (docs/ARCHITECTURE.md §10). Every action is recorded with its actor and the artifact versions
 * the human was shown, in the same transaction as the engine transition it causes. Approvals bind to those versions:
 * a stale approval (another generation, other versions, or versions replaced since) is a {@code 409}.
 * There is no merge action.
 */
@Service
public class ApprovalService {

    public enum RejectMode { REPLAN, ABORT }

    private final RunEngine engine;
    private final HumanActionRepository actions;
    private final AppClock clock;
    private final TransactionTemplate tx;

    ApprovalService(RunEngine engine, HumanActionRepository actions, AppClock clock, TransactionTemplate tx) {
        this.engine = engine;
        this.actions = actions;
        this.clock = clock;
        this.tx = tx;
    }

    /**
     * @param generation         optional: the generation the human reviewed
     * @param artifactVersionIds optional: the exact versions the human reviewed
     */
    public void approve(UUID runId, String stageId, String actor, String comment, Integer generation,
                        List<Long> artifactVersionIds) {
        engine.withCheckpoint(runId, stageId, AwaitingKind.APPROVAL, cp -> {
            if (generation != null && generation != cp.generation()) {
                throw new ConflictException("stale approval: you reviewed generation " + generation + " of " + stageId
                        + ", but generation " + cp.generation() + " is waiting now");
            }
            if (artifactVersionIds != null && !new HashSet<>(artifactVersionIds).equals(new HashSet<>(cp.shownArtifactIds()))) {
                throw new ConflictException("stale approval: the artifact versions you reviewed " + artifactVersionIds
                        + " are not the ones awaiting approval " + cp.shownArtifactIds());
            }
            List<String> stale = cp.staleArtifacts();
            if (!stale.isEmpty()) {
                throw new ConflictException("stale approval: artifacts changed since they were shown: " + stale);
            }
            record(runId, cp.stageId(), cp.generation(), "APPROVE", actor, comment, cp.shownArtifactIds());
            cp.approve(actor, comment);
            return null;
        });
    }

    public void reject(UUID runId, String stageId, String actor, String feedback, RejectMode mode) {
        if (feedback == null || feedback.isBlank()) {
            throw new BadRequestException("feedback must not be blank");
        }
        engine.withCheckpoint(runId, stageId, AwaitingKind.APPROVAL, cp -> {
            record(runId, cp.stageId(), cp.generation(), mode == RejectMode.REPLAN ? "REJECT_REPLAN" : "REJECT_ABORT",
                    actor, feedback, cp.shownArtifactIds());
            if (mode == RejectMode.REPLAN) {
                cp.rejectAndReplan(actor, feedback);
            } else {
                cp.rejectAndAbort(actor, feedback);
            }
            return null;
        });
    }

    /** @param answers {@code {<questionId>: "text"}} */
    public void answer(UUID runId, String actor, JsonNode answers) {
        if (answers == null || !answers.isObject() || answers.isEmpty()) {
            throw new BadRequestException("answers must be a non-empty object {questionId: text}");
        }
        engine.withCheckpoint(runId, null, AwaitingKind.CLARIFICATION, cp -> {
            record(runId, cp.stageId(), cp.generation(), "CLARIFY", actor, Json.canonical(answers), cp.shownArtifactIds());
            cp.answer(actor, answers);
            return null;
        });
    }

    public void stop(UUID runId, String actor, String reason) {
        engine.stop(runId, actor, reason);
        tx.executeWithoutResult(s -> record(runId, null, null, "STOP", actor, reason, List.of()));
    }

    private void record(UUID runId, String stageId, Integer generation, String action, String actor, String comment,
                        List<Long> shown) {
        actions.save(new HumanAction(runId, stageId, generation, action, actor, comment, Json.write(shown), clock.instant()));
    }
}
