package com.jyothi.orchestrator.gate;

import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * What a gate sees.
 *
 * @param artifacts   context artifacts plus (for exit gates) what this attempt produced
 * @param stageStates current state of every stage in the run, by id
 * @param handle      the attempt's worktree for writing stages, else null
 * @param diff        the stage's change for writing stages (lazy), else null
 * @param headRef     the commit this attempt produced, else null
 * @param runBaseRef  the run's baseline ({@code v1.1-layer1}), e.g. for applied migrations
 */
public record GateContext(
        UUID runId,
        StageDefinition stage,
        Map<String, ArtifactRef> artifacts,
        Map<String, String> stageStates,
        WorkspaceHandle handle,
        Supplier<Diff> diff,
        String headRef,
        String runBaseRef) {

    public Optional<ArtifactRef> artifact(String key) {
        return Optional.ofNullable(artifacts.get(key));
    }
}
