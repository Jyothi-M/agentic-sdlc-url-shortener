package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.workflow.StageDefinition;

/**
 * What to do after a failed attempt (docs/ARCHITECTURE.md §8), as a pure function:
 * hard violation → fail; retryable with attempts left → retry (if the run's retry budget allows);
 * then the fallback agent once; then {@code onFailure.replanFrom} while re-plans are left; else fail.
 */
public final class FailurePolicy {

    public enum Action { RETRY, RETRY_BUDGET_EXHAUSTED, FALLBACK, REPLAN, FAIL }

    /**
     * @param primaryAttempts attempts with the primary agent so far in this generation (including the failed one)
     * @param fallbackUsed    the fallback agent has already had its attempt in this generation
     */
    public record Facts(StageDefinition stage, int primaryAttempts, boolean fallbackUsed, boolean hard, boolean retryable,
                        int retriesUsed, int maxRetries, int replansUsed, int maxReplans) {}

    private FailurePolicy() {}

    public static Action decide(Facts f) {
        if (f.hard()) {
            return Action.FAIL;
        }
        if (f.retryable() && !f.fallbackUsed() && f.primaryAttempts() < f.stage().retry().maxAttempts()) {
            return f.retriesUsed() < f.maxRetries() ? Action.RETRY : Action.RETRY_BUDGET_EXHAUSTED;
        }
        if (f.stage().fallbackAgent() != null && !f.fallbackUsed()) {
            return Action.FALLBACK;
        }
        if (f.stage().replanFrom() != null && f.replansUsed() < f.maxReplans()) {
            return Action.REPLAN;
        }
        return Action.FAIL;
    }
}
