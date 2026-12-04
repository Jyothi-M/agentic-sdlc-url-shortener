package com.jyothi.orchestrator.run;

import java.time.Duration;

/** Budgets pinned on a run at creation (the configured maxima, optionally lowered per run). */
public record RunBudgets(Duration maxWallTime, int maxAgentCalls, int maxRetries, int maxReplans) {

    /** Per-run overrides may only lower the configured limits. */
    public RunBudgets capTo(RunBudgets max) {
        return new RunBudgets(
                maxWallTime == null || maxWallTime.compareTo(max.maxWallTime) > 0 ? max.maxWallTime : maxWallTime,
                maxAgentCalls <= 0 ? max.maxAgentCalls : Math.min(maxAgentCalls, max.maxAgentCalls),
                maxRetries < 0 ? max.maxRetries : Math.min(maxRetries, max.maxRetries),
                maxReplans < 0 ? max.maxReplans : Math.min(maxReplans, max.maxReplans));
    }
}
