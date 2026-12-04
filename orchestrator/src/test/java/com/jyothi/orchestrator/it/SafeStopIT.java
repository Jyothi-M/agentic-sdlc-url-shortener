package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.jyothi.orchestrator.agent.fake.FakeScript;
import com.jyothi.orchestrator.common.ApiErrors.UnavailableException;
import com.jyothi.orchestrator.run.AttemptOutcome;
import com.jyothi.orchestrator.run.RunBudgets;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R10: stop, kill switch, budgets and timeouts all end in a rollback and HALTED. */
class SafeStopIT extends EngineITBase {

    @Test
    void stopMidStageCancelsTheRunningAgentAndRollsBack() throws Exception {
        FakeScript impl = scripts.script("implementation").block();
        UUID id = start("Links should be able to expire");
        assertThat(impl.awaitEntered(30)).isTrue();

        approvals.stop(id, "human:alice", "wrong requirement");
        RunView run = settleTo(id, RunState.HALTED);
        await().atMost(Duration.ofSeconds(10)).until(() -> scripts.running() == 0); // the agent was interrupted
        assertThat(stage(run, "implementation").attempts().get(0).outcome()).isEqualTo(AttemptOutcome.CANCELLED);
        assertThat(stage(run, "implementation").state()).isEqualTo(StageState.ROLLED_BACK);
        assertThat(workspace.log()).contains("compensate:implementation:1:reset-worktree");
        assertThat(run.stateReason()).contains("stopped by human:alice");
    }

    @Test
    void killSwitchHaltsLiveRunsAndRefusesNewOnes() throws Exception {
        FakeScript design = scripts.script("design").block();
        UUID id = start("Links should be able to expire");
        assertThat(design.awaitEntered(30)).isTrue();

        engine.setKillSwitch(true, "human:ops");
        assertThat(settleTo(id, RunState.HALTED).stateReason()).contains("kill switch");
        assertThatThrownBy(() -> start("another one")).isInstanceOf(UnavailableException.class);
        engine.setKillSwitch(false, "human:ops");
    }

    @Test
    void agentCallBudgetHaltsBeforeDispatching() {
        UUID id = engine.createRun("Links should be able to expire", "human:tester", new RunBudgets(null, 3, -1, -1));
        RunView run = settleTo(id, RunState.HALTED);
        assertThat(run.stateReason()).contains("max-agent-calls");
        assertThat(run.budgets().get("agentCalls").used()).isEqualTo(3);
        assertThat(stage(run, "design").attempts()).isEmpty();
    }

    @Test
    void retryBudgetHalts() {
        scripts.script("intake").alwaysFail();
        UUID id = engine.createRun("Links should be able to expire", "human:tester", new RunBudgets(null, 0, 1, -1));
        RunView run = settleTo(id, RunState.HALTED);
        assertThat(run.stateReason()).contains("max-retries");
        assertThat(stage(run, "intake").attempts()).hasSize(2);
    }

    @Test
    void wallTimeBudgetExcludesNothingButActiveWorkAndHalts() {
        scripts.script("implementation").takes(Duration.ofHours(3));
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.HALTED);
        assertThat(run.stateReason()).contains("max-wall-time");
        assertThat(stage(run, "tests").attempts()).isEmpty();
    }

    @Test
    void humanWaitTimeOutHaltsButDoesNotCountAgainstWallTime() {
        UUID id = start("Links should be able to expire");
        settleTo(id, RunState.AWAITING_APPROVAL);
        clock.advance(Duration.ofDays(6)); // far beyond max-wall-time, but it is human wait
        engine.tick(id);
        assertThat(queries.view(id).state()).isEqualTo(RunState.AWAITING_APPROVAL);
        clock.advance(Duration.ofDays(1).plusSeconds(1));
        engine.tick(id);
        RunView run = settleTo(id, RunState.HALTED);
        assertThat(run.stateReason()).contains("human wait timed out at final-approval");
    }

    @Test
    void attemptTimeoutCancelsTheAgentAndRetries() throws Exception {
        FakeScript intake = scripts.script("intake").block();
        UUID id = start("Links should be able to expire");
        assertThat(intake.awaitEntered(30)).isTrue();
        clock.advance(Duration.ofMinutes(11)); // intake timeout is 10m
        engine.tick(id);
        intake.release();
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(stage(run, "intake").attempts().get(0).failureReason()).contains("timed out");
        assertThat(stage(run, "intake").attempts().get(1).outcome()).isEqualTo(AttemptOutcome.SUCCEEDED);
    }
}
