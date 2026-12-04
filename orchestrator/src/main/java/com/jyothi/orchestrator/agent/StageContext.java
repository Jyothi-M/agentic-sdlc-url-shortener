package com.jyothi.orchestrator.agent;

import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workspace.WorkspaceHandle;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Everything an agent gets (docs/ARCHITECTURE.md §6). Stages share data only through artifacts: {@code artifacts}
 * holds the latest valid version of every artifact made by the stage's ancestors and by humans. No credentials.
 *
 * @param workspace the attempt's fresh worktree for writing stages, else null
 */
public record StageContext(
        UUID runId,
        String requirement,
        StageDefinition stage,
        int generation,
        int attempt,
        String agent,
        boolean fallback,
        Map<String, ArtifactRef> artifacts,
        List<Feedback> feedback,
        WorkspaceHandle workspace,
        Budget budget,
        String baseRef,
        String branch,
        String auditHeadHash) {

    public Optional<ArtifactRef> artifact(String key) {
        return Optional.ofNullable(artifacts.get(key));
    }
}
