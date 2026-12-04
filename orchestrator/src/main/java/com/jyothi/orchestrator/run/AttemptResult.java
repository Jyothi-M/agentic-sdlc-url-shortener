package com.jyothi.orchestrator.run;

import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.ProducedDecision;
import com.jyothi.orchestrator.agent.Usage;
import com.jyothi.orchestrator.gate.Finding;
import java.util.List;

/** Outcome of one attempt, computed outside any transaction and then committed by the engine. */
record AttemptResult(
        Status status,
        boolean hard,
        boolean retryable,
        String failureReason,
        List<Finding> findings,
        List<GateRecord> gates,
        List<ProducedArtifact> produced,
        List<ProducedDecision> decisions,
        boolean highImpact,
        String highImpactReason,
        Usage usage) {

    enum Status { SUCCEEDED, NEEDS_HUMAN, FAILED }

    record GateRecord(String gate, String phase, boolean passed, boolean hard, List<Finding> findings) {}

    static AttemptResult failed(String reason, boolean retryable, boolean hard, List<Finding> findings,
                                List<GateRecord> gates, List<ProducedArtifact> produced, Usage usage) {
        return new AttemptResult(Status.FAILED, hard, retryable, reason, findings, gates, produced, List.of(), false,
                null, usage);
    }

    static AttemptResult crashed(RuntimeException e) {
        return failed("agent error: " + e.getClass().getSimpleName() + ": " + e.getMessage(), true, false, List.of(),
                List.of(), List.of(), Usage.NONE);
    }
}
