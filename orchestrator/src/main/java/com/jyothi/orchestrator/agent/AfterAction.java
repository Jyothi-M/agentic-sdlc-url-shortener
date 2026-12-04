package com.jyothi.orchestrator.agent;

import java.util.List;

/**
 * A deterministic built-in step run after a stage's agent succeeds and before its exit gates
 * ({@code afterAgent:} in {@code sdlc.yml}), e.g. {@code builtin:open-draft-pr}.
 */
public interface AfterAction {

    String name();

    /** @param produced what the agent produced in this attempt */
    AgentResult run(StageContext context, List<ProducedArtifact> produced) throws InterruptedException;
}
