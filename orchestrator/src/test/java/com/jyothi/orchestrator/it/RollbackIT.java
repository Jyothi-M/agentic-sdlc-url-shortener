package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.approval.ApprovalService.RejectMode;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R9: compensations in reverse topological order; history is kept; a failing compensation flags clean-up. */
class RollbackIT extends EngineITBase {

    @Test
    void runFailingAfterThePrStepClosesThePrAndRollsBackInReverseOrder() {
        scripts.script("release-readiness").omit("release-checklist"); // exit gate fails on every attempt
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);

        assertThat(workspace.log()).contains("pr:closed:" + workspace.log().stream()
                .filter(l -> l.startsWith("pr:open:")).findFirst().orElseThrow().substring("pr:open:".length()));
        assertThat(workspace.pullRequest(id)).isEmpty();
        List<String> compensations = workspace.log().stream().filter(l -> l.startsWith("compensate:")).toList();
        assertThat(compensations).containsExactly(
                "compensate:release-readiness:1:" + Workspace.CLOSE_PR_AND_DELETE_BRANCH,
                "compensate:join:1:" + Workspace.RESET_WORKTREE,
                "compensate:docs:1:" + Workspace.DROP_WORKTREE,
                "compensate:tests:1:" + Workspace.DROP_WORKTREE,
                "compensate:implementation:1:" + Workspace.RESET_WORKTREE);
        assertThat(current(run)).filteredOn(s -> !s.attempts().isEmpty())
                .allMatch(s -> s.state() == StageState.ROLLED_BACK);
        assertThat(stage(run, "final-approval").state()).isEqualTo(StageState.PENDING);
        assertThat(run.cleanupRequired()).isFalse();
        // history is never deleted
        assertThat(artifacts.latest(id, "pull-request")).isPresent();
        assertThat(decisions.all(id)).filteredOn(d -> d.type() == DecisionType.ROLLBACK).hasSize(5);
        assertThat(audit.verify(id).valid()).isTrue();
    }

    @Test
    void rejectWithAbortRollsBackAndEndsRolledBack() {
        UUID id = start("Links should be able to expire");
        settleTo(id, RunState.AWAITING_APPROVAL);
        approvals.reject(id, "final-approval", "human:alice", "not wanted after all", RejectMode.ABORT);
        RunView run = settleTo(id, RunState.ROLLED_BACK);
        assertThat(stage(run, "final-approval").state()).isEqualTo(StageState.ROLLED_BACK);
        assertThat(workspace.pullRequest(id)).isEmpty();
        assertThat(run.stateReason()).contains("abort");
    }

    @Test
    void aCompensationThatKeepsFailingSetsCleanupRequired() {
        workspace.failCompensation(Workspace.RESET_WORKTREE, 10);
        scripts.script("tests").alwaysFail();
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);
        assertThat(run.cleanupRequired()).isTrue();
        assertThat(workspace.log().stream().filter(l -> l.startsWith("compensate-failed:implementation")).count()).isEqualTo(3);
        assertThat(queries.view(id).stages()).isNotEmpty();
    }
}
