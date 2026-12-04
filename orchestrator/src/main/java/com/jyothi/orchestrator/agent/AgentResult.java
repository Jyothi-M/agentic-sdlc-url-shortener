package com.jyothi.orchestrator.agent;

import java.util.List;

/**
 * What an agent returns.
 *
 * @param retryable  for {@link Status#FAILED}: whether another attempt with the same agent may help
 * @param highImpact the stage's output needs a human when {@code requiresApproval: when-high-impact}
 */
public record AgentResult(
        Status status,
        boolean retryable,
        String failureReason,
        List<ProducedArtifact> artifacts,
        List<ProducedDecision> decisions,
        boolean highImpact,
        String highImpactReason,
        Usage usage) {

    public enum Status { SUCCEEDED, FAILED, NEEDS_HUMAN }

    public AgentResult {
        artifacts = List.copyOf(artifacts);
        decisions = List.copyOf(decisions);
    }

    public static AgentResult succeeded(List<ProducedArtifact> artifacts) {
        return new AgentResult(Status.SUCCEEDED, false, null, artifacts, List.of(), false, null, Usage.NONE);
    }

    public static AgentResult failed(String reason, boolean retryable) {
        return new AgentResult(Status.FAILED, retryable, reason, List.of(), List.of(), false, null, Usage.NONE);
    }

    public AgentResult withHighImpact(String reason) {
        return new AgentResult(status, retryable, failureReason, artifacts, decisions, true, reason, usage);
    }
}
