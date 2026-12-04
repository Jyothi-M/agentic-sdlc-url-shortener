package com.jyothi.orchestrator.policy;

import com.jyothi.orchestrator.agent.PrePushCheck;
import com.jyothi.orchestrator.gate.Finding;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Hard guardrails on the whole run diff, right before the branch is pushed. */
@Component
class PolicyPrePushCheck implements PrePushCheck {

    private final PolicyService policies;
    private final com.jyothi.orchestrator.workspace.Workspace workspace;

    PolicyPrePushCheck(PolicyService policies, com.jyothi.orchestrator.workspace.Workspace workspace) {
        this.policies = policies;
        this.workspace = workspace;
    }

    @Override
    public List<String> violations(UUID runId, String baseRef, String ref) {
        PolicyInput input = policies.input(workspace.diff(baseRef, ref), baseRef, ref, baseRef, List.of(), Set.of());
        return policies.evaluate(input, true).stream().map(Finding::toString).toList();
    }
}
