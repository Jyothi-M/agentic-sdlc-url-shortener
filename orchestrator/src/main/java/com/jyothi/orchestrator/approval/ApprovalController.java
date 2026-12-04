package com.jyothi.orchestrator.approval;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.common.Actors;
import com.jyothi.orchestrator.common.ApiErrors.BadRequestException;
import com.jyothi.orchestrator.run.RunQueries;
import com.jyothi.orchestrator.run.RunViews.RunView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Human checkpoints. The actor comes from {@code X-Actor} (recorded, not verified). There is no merge endpoint. */
@RestController
@RequestMapping("/api/v1/runs/{runId}")
@Tag(name = "Checkpoints", description = "Approve, reject, answer clarifications, stop")
class ApprovalController {

    private final ApprovalService approvals;
    private final RunQueries queries;

    ApprovalController(ApprovalService approvals, RunQueries queries) {
        this.approvals = approvals;
        this.queries = queries;
    }

    /** {@code generation} and {@code artifactVersionIds} are optional; when sent, they must match what is waiting. */
    record ApproveRequest(String comment, Integer generation, List<Long> artifactVersionIds) {}

    /** @param mode {@code replan} (default) or {@code abort} */
    record RejectRequest(String feedback, String mode) {}

    record ClarificationsRequest(JsonNode answers) {}

    record StopRequest(String reason) {}

    @PostMapping("/stages/{stageId}/approve")
    @Operation(summary = "Approve a waiting stage (409 if it isn't waiting or the versions shown are stale)")
    RunView approve(@PathVariable UUID runId, @PathVariable String stageId,
                    @RequestBody(required = false) ApproveRequest request,
                    @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        ApproveRequest r = request == null ? new ApproveRequest(null, null, null) : request;
        approvals.approve(runId, stageId, Actors.human(actor), r.comment(), r.generation(), r.artifactVersionIds());
        return queries.view(runId);
    }

    @PostMapping("/stages/{stageId}/reject")
    @Operation(summary = "Reject with feedback: re-plan from the stage's rework target, or abort (rollback)")
    RunView reject(@PathVariable UUID runId, @PathVariable String stageId, @RequestBody RejectRequest request,
                   @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        approvals.reject(runId, stageId, Actors.human(actor), request.feedback(), mode(request.mode()));
        return queries.view(runId);
    }

    @PostMapping("/clarifications")
    @Operation(summary = "Answer open clarification questions: {answers: {questionId: text}}; re-plans the asking stage")
    RunView answer(@PathVariable UUID runId, @RequestBody ClarificationsRequest request,
                   @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        approvals.answer(runId, Actors.human(actor), request.answers());
        return queries.view(runId);
    }

    @PostMapping("/stop")
    @Operation(summary = "Safe-stop: cancel agents and checkpoints, roll back, HALTED")
    RunView stop(@PathVariable UUID runId, @RequestBody(required = false) StopRequest request,
                 @RequestHeader(value = Actors.HEADER, required = false) String actor) {
        approvals.stop(runId, Actors.human(actor), request == null ? null : request.reason());
        return queries.view(runId);
    }

    private static ApprovalService.RejectMode mode(String mode) {
        if (mode == null || mode.isBlank()) {
            return ApprovalService.RejectMode.REPLAN;
        }
        try {
            return ApprovalService.RejectMode.valueOf(mode.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("mode must be replan or abort");
        }
    }
}
