package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jyothi.orchestrator.agent.fake.FakeAgentScripts.Invocation;
import com.jyothi.orchestrator.approval.ApprovalService.RejectMode;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.common.ApiErrors.ConflictException;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.AwaitingKind;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R6 (high impact waits, stale approval 409) and R14 (re-planning by generation, bounded by max-replans). */
class ReplanIT extends EngineITBase {

    private void highImpact() {
        var report = Json.object();
        report.putObject("highImpact").put("schemaMigration", true).put("security", false).put("newDependency", false);
        report.put("rationale", "adds an expires_at column");
        report.putArray("declaredDependencies");
        scripts.script("impact-analysis").produce("impact-report", report);
    }

    @Test
    void clarificationAnswerReplansFromAmbiguityCheckAsGenerationTwo() {
        scripts.script("ambiguity-check").askClarification("Should expired links return 404 or 410?");
        UUID id = start("Links should be able to expire");
        RunView waiting = settleTo(id, RunState.AWAITING_CLARIFICATION);
        assertThat(waiting.pendingCheckpoint().type()).isEqualTo(AwaitingKind.CLARIFICATION);
        assertThat(waiting.pendingCheckpoint().questions()).hasSize(1);
        assertThat(stage(waiting, "impact-analysis").state()).isEqualTo(StageState.PENDING);

        approvals.answer(id, "human:alice", Json.object().put("q1", "410 Gone"));
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);

        assertThat(generations(run, "ambiguity-check")).extracting(s -> s.state())
                .containsExactly(StageState.INVALIDATED, StageState.SUCCEEDED);
        assertThat(generations(run, "intake")).hasSize(1); // unaffected stages keep their results
        assertThat(stage(run, "final-approval").generation()).isEqualTo(2);
        ArtifactRef report = artifacts.latest(id, "ambiguity-report").orElseThrow();
        assertThat(report.version()).isEqualTo(2);
        assertThat(report.supersedes()).isNotNull();
        Invocation second = scripts.invocations("ambiguity-check").get(1);
        assertThat(second.generation()).isEqualTo(2);
        assertThat(second.artifacts()).containsKey("clarifications");
        assertThat(run.budgets().get("replans").used()).isEqualTo(1);
    }

    @Test
    void highImpactDesignWaitsAndRejectionReplansDesignWithFeedback() {
        highImpact();
        UUID id = start("Links should be able to expire");
        RunView waiting = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(waiting.pendingCheckpoint().stageId()).isEqualTo("design-approval");
        assertThat(waiting.pendingCheckpoint().reworkTarget()).isEqualTo("design");
        assertThat(waiting.pendingCheckpoint().artifacts()).extracting(a -> a.key()).contains("design-doc", "impact-report");
        assertThat(stage(waiting, "implementation").state()).isEqualTo(StageState.PENDING);

        approvals.reject(id, "design-approval", "human:alice", "use a nullable column", RejectMode.REPLAN);
        RunView again = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(again.pendingCheckpoint().stageId()).isEqualTo("design-approval");
        assertThat(again.pendingCheckpoint().generation()).isEqualTo(2);
        assertThat(generations(again, "design")).extracting(s -> s.state())
                .containsExactly(StageState.INVALIDATED, StageState.SUCCEEDED);
        assertThat(generations(again, "impact-analysis")).hasSize(1);
        ArtifactRef designV2 = artifacts.latest(id, "design-doc").orElseThrow();
        assertThat(designV2.version()).isEqualTo(2);
        Invocation redesign = scripts.invocations("design").get(1);
        assertThat(redesign.feedback()).anyMatch(f -> f.source().equals("design-feedback v1")
                && f.details().path("feedback").asText().equals("use a nullable column"));
        assertThat(decisions.all(id)).extracting(d -> d.type()).contains(DecisionType.REJECTION, DecisionType.REPLAN);

        // approving what was shown for generation 1 is stale
        assertThatThrownBy(() -> approvals.approve(id, "design-approval", "human:alice", "ok", 1, null))
                .isInstanceOf(ConflictException.class).hasMessageContaining("generation 1");
        List<Long> v1Ids = List.of(artifacts.all(id).stream().filter(a -> a.key().equals("design-doc") && a.version() == 1)
                .findFirst().orElseThrow().id());
        assertThatThrownBy(() -> approvals.approve(id, "design-approval", "human:alice", "ok", null, v1Ids))
                .isInstanceOf(ConflictException.class);

        approvals.approve(id, "design-approval", "human:alice", "ok", 2, again.pendingCheckpoint().artifacts()
                .stream().map(a -> a.id()).toList());
        RunView done = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(done.pendingCheckpoint().stageId()).isEqualTo("final-approval");
        assertThat(scripts.invocations("implementation").get(0).artifacts()).containsEntry("design-doc", 2);
    }

    @Test
    void validationFailureReplansFromImplementationWithTheReportAsFeedback() {
        workspace.failVerify(1);
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(generations(run, "implementation")).extracting(s -> s.state())
                .containsExactly(StageState.INVALIDATED, StageState.SUCCEEDED);
        assertThat(generations(run, "validation")).extracting(s -> s.state())
                .containsExactly(StageState.INVALIDATED, StageState.SUCCEEDED);
        assertThat(generations(run, "design")).hasSize(1);
        Invocation rework = scripts.invocations("implementation").get(1);
        assertThat(rework.feedback()).anyMatch(f -> f.source().startsWith("validation-report")
                && f.details().path("green").asBoolean(true) == false);
        // the invalidated generation's side effects were compensated
        assertThat(workspace.log()).contains("compensate:implementation:1:reset-worktree", "compensate:join:1:reset-worktree");
    }

    @Test
    void maxReplansIsRespected() {
        workspace.failVerify(100);
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);
        assertThat(run.budgets().get("replans").used()).isEqualTo(3);
        assertThat(stage(run, "validation").generation()).isEqualTo(4);
    }

    @Test
    void finalApprovalRejectionReplansFromImplementation() {
        UUID id = start("Links should be able to expire");
        settleTo(id, RunState.AWAITING_APPROVAL);
        approvals.reject(id, "final-approval", "human:alice", "handle the 410 case", RejectMode.REPLAN);
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(stage(run, "implementation").generation()).isEqualTo(2);
        assertThat(stage(run, "final-approval").generation()).isEqualTo(2);
        assertThat(artifacts.latest(id, "release-feedback")).isPresent();
        // the draft PR of generation 1 was closed by the invalidation; generation 2 opened a new one
        assertThat(workspace.log()).contains("compensate:release-readiness:1:close-pr-and-delete-branch");
        assertThat(workspace.pullRequest(id)).isPresent();
    }
}
