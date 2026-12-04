package com.jyothi.orchestrator.agent.builtin;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workspace.MergeOutcome;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * {@code builtin:merge} (the join): merges the change-sets of the stage's dependencies onto their common base,
 * in {@code dependsOn} order (tests, then docs). Writes a {@code merge-result}; the {@code merged-cleanly}
 * gate fails the attempt on conflicts.
 */
@Component
public class MergeAgent implements Agent {

    private final Workspace workspace;

    public MergeAgent(Workspace workspace) {
        this.workspace = workspace;
    }

    @Override
    public String name() {
        return "builtin:merge";
    }

    @Override
    public AgentResult execute(StageContext context) {
        List<ArtifactRef> changeSets = context.stage().dependsOn().stream()
                .map(dep -> context.artifact(dep + "-change-set")).flatMap(Optional::stream).toList();
        if (changeSets.isEmpty()) {
            return AgentResult.failed("no change-sets from " + context.stage().dependsOn() + " to merge", false);
        }
        String base = changeSets.get(0).content().path("baseCommit").asText();
        List<String> commits = changeSets.stream().map(c -> c.content().path("commit").asText()).toList();
        MergeOutcome outcome = workspace.merge(context.runId(), context.stage().id(), context.generation(),
                context.branch(), base, commits,
                "sdlc " + context.runId() + ": join " + changeSets.stream().map(ArtifactRef::label).toList());
        ObjectNode result = Json.object();
        result.put("clean", outcome.clean());
        result.put("baseCommit", base);
        if (outcome.commit() != null) {
            result.put("commit", outcome.commit());
        }
        result.set("merged", Json.valueToTree(changeSets.stream().map(ArtifactRef::label).toList()));
        result.set("conflicts", Json.valueToTree(outcome.conflicts()));
        return AgentResult.succeeded(List.of(new ProducedArtifact("merge-result", result)));
    }
}
