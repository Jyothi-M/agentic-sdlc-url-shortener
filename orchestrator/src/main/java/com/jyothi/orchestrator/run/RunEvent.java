package com.jyothi.orchestrator.run;

import java.time.Duration;
import java.util.UUID;

/**
 * Published after each committed engine transaction, for {@code metrics} and {@code report} (which listen;
 * the engine never depends on them).
 *
 * @param outcome e.g. a run's terminal state, or an attempt's outcome
 */
public record RunEvent(UUID runId, Type type, String stageId, String outcome, Duration duration, String agent, long tokens) {

    public enum Type {
        RUN_STARTED, RUN_COMPLETED, STAGE_ATTEMPT_FINISHED, RETRY, FALLBACK, REPLAN, ROLLBACK, AGENT_CALL,
        HUMAN_WAIT, CHANGED
    }

    static RunEvent of(UUID runId, Type type, String stageId, String outcome) {
        return new RunEvent(runId, type, stageId, outcome, null, null, 0);
    }
}
