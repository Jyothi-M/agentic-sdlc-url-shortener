package com.jyothi.orchestrator.run;

import static com.jyothi.orchestrator.run.FailurePolicy.Action.FAIL;
import static com.jyothi.orchestrator.run.FailurePolicy.Action.FALLBACK;
import static com.jyothi.orchestrator.run.FailurePolicy.Action.REPLAN;
import static com.jyothi.orchestrator.run.FailurePolicy.Action.RETRY;
import static com.jyothi.orchestrator.run.FailurePolicy.Action.RETRY_BUDGET_EXHAUSTED;
import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.workflow.ApprovalMode;
import com.jyothi.orchestrator.workflow.RetryPolicy;
import com.jyothi.orchestrator.workflow.StageDefinition;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Backoff arithmetic, the §8 decision table and per-run budget caps. */
class FailureHandlingTest {

    static final RetryPolicy RETRY_3 = new RetryPolicy(3, Duration.ofSeconds(2), 2.0, Duration.ofSeconds(5));

    static StageDefinition stage(int maxAttempts, String fallback, String replanFrom) {
        return new StageDefinition("s", List.of(), "a", fallback, List.of(), List.of(),
                new RetryPolicy(maxAttempts, Duration.ofSeconds(1), 2.0, Duration.ofMinutes(1)), ApprovalMode.NEVER,
                Duration.ofMinutes(10), "none", null, List.of(), replanFrom, "s-feedback", null);
    }

    static FailurePolicy.Action decide(StageDefinition s, int primary, boolean fallbackUsed, boolean hard,
                                       boolean retryable, int retriesUsed, int replansUsed) {
        return FailurePolicy.decide(new FailurePolicy.Facts(s, primary, fallbackUsed, hard, retryable, retriesUsed, 10,
                replansUsed, 3));
    }

    @Test
    void backoffIsExponentialCappedAndJittered() {
        assertThat(Backoff.delay(RETRY_3, 1, 0, 0.9)).isEqualTo(Duration.ofSeconds(2));
        assertThat(Backoff.delay(RETRY_3, 2, 0, 0.9)).isEqualTo(Duration.ofSeconds(4));
        assertThat(Backoff.delay(RETRY_3, 3, 0, 0.9)).isEqualTo(Duration.ofSeconds(5));
        assertThat(Backoff.delay(RETRY_3, 1, 0.2, 0.5)).isEqualTo(Duration.ofMillis(2200));
        assertThat(Backoff.delay(RETRY_3, 1, 0.2, 0.0)).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void retryThenFallbackThenReplanThenFail() {
        StageDefinition s = stage(2, "fb", "up");
        assertThat(decide(s, 1, false, false, true, 0, 0)).isEqualTo(RETRY);
        assertThat(decide(s, 2, false, false, true, 1, 0)).isEqualTo(FALLBACK);
        assertThat(decide(s, 2, true, false, true, 1, 0)).isEqualTo(REPLAN);
        assertThat(decide(s, 2, true, false, true, 1, 3)).isEqualTo(FAIL);
        assertThat(decide(stage(2, null, null), 2, false, false, true, 1, 0)).isEqualTo(FAIL);
    }

    @Test
    void hardViolationsSkipEverything() {
        assertThat(decide(stage(3, "fb", "up"), 1, false, true, true, 0, 0)).isEqualTo(FAIL);
    }

    @Test
    void nonRetryableFailuresGoStraightToTheFallback() {
        assertThat(decide(stage(3, "fb", null), 1, false, false, false, 0, 0)).isEqualTo(FALLBACK);
    }

    @Test
    void runRetryBudgetIsEnforced() {
        assertThat(decide(stage(3, "fb", null), 1, false, false, true, 10, 0)).isEqualTo(RETRY_BUDGET_EXHAUSTED);
    }

    @Test
    void perRunBudgetsCanOnlyLowerTheConfiguredOnes() {
        RunBudgets max = new RunBudgets(Duration.ofHours(2), 60, 10, 3);
        assertThat(new RunBudgets(Duration.ofHours(5), 100, 20, 9).capTo(max)).isEqualTo(max);
        assertThat(new RunBudgets(Duration.ofMinutes(5), 3, 0, 1).capTo(max))
                .isEqualTo(new RunBudgets(Duration.ofMinutes(5), 3, 0, 1));
        assertThat(new RunBudgets(null, 0, -1, -1).capTo(max)).isEqualTo(max);
    }
}
