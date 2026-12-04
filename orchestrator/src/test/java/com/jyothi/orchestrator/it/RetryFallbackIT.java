package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.agent.fake.FakeAgentScripts.Invocation;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.run.AttemptOutcome;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.AttemptView;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.StageState;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R2 (gates), R7 (bounded retries with backoff), R8 (fallback). */
class RetryFallbackIT extends EngineITBase {

    @Test
    void failsTwiceThenSucceedsWithExponentialBackoff() {
        scripts.script("intake").failTimes(2);
        Instant t0 = now();
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);

        StageView intake = stage(run, "intake");
        assertThat(intake.attempts()).extracting(AttemptView::outcome)
                .containsExactly(AttemptOutcome.FAILED, AttemptOutcome.FAILED, AttemptOutcome.SUCCEEDED);
        // backoff 2s then 4s (initial 2s, multiplier 2, no jitter in tests)
        assertThat(intake.attempts().get(1).startedAt()).isEqualTo(t0.plus(Duration.ofSeconds(2)));
        assertThat(intake.attempts().get(2).startedAt()).isEqualTo(t0.plus(Duration.ofSeconds(6)));
        assertThat(run.budgets().get("retries").used()).isEqualTo(2);
        assertThat(decisions.all(id)).filteredOn(d -> d.type() == DecisionType.RETRY).hasSize(2);
    }

    @Test
    void retriesExhaustedFailTheRunWithoutAFallback() {
        scripts.script("intake").alwaysFail();
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.FAILED);
        assertThat(stage(run, "intake").attempts()).hasSize(3);
        assertThat(stage(run, "intake").state()).isEqualTo(StageState.ROLLED_BACK);
        assertThat(stage(run, "ambiguity-check").state()).isEqualTo(StageState.PENDING);
        assertThat(run.stateReason()).contains("intake failed");
    }

    @Test
    void primaryAlwaysFailsAndTheFallbackSucceeds() {
        scripts.script("implementation", "claude-code").alwaysFail();
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);

        List<AttemptView> attempts = stage(run, "implementation").attempts();
        assertThat(attempts).extracting(AttemptView::agent)
                .containsExactly("claude-code", "claude-code", "claude-code-conservative");
        assertThat(attempts).extracting(AttemptView::fallback).containsExactly(false, false, true);
        assertThat(attempts.get(2).outcome()).isEqualTo(AttemptOutcome.SUCCEEDED);
        assertThat(decisions.all(id)).anyMatch(d -> d.type() == DecisionType.FALLBACK && d.stageId().equals("implementation"));
    }

    @Test
    void failingExitGateFailsTheAttemptAndItsFindingsAreFeedbackForTheRetry() {
        scripts.script("design").omitOnce("design-doc");
        UUID id = start("Links should be able to expire");
        RunView run = settleTo(id, RunState.AWAITING_APPROVAL);

        StageView design = stage(run, "design");
        assertThat(design.attempts()).extracting(AttemptView::outcome)
                .containsExactly(AttemptOutcome.FAILED, AttemptOutcome.SUCCEEDED);
        assertThat(design.attempts().get(0).failureReason()).contains("artifact-present:design-doc");
        Invocation retry = scripts.invocations("design").get(1);
        assertThat(retry.feedback()).hasSize(1);
        assertThat(retry.feedback().get(0).details().toString()).contains("design-doc");
    }
}
