package com.jyothi.orchestrator.agent.builtin;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workspace.CommandResult;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.List;
import org.springframework.stereotype.Component;

/** {@code builtin:mvn-verify}: {@code ./mvnw -B verify} on the merged commit; writes a {@code validation-report}. */
@Component
public class MvnVerifyAgent implements Agent {

    private final Workspace workspace;

    public MvnVerifyAgent(Workspace workspace) {
        this.workspace = workspace;
    }

    @Override
    public String name() {
        return "builtin:mvn-verify";
    }

    @Override
    public AgentResult execute(StageContext context) {
        String commit = context.artifact("merge-result").map(m -> m.content().path("commit").asText(null)).orElse(null);
        if (commit == null) {
            return AgentResult.failed("no merged commit to verify", false);
        }
        CommandResult result = workspace.verify(context.runId(), commit);
        ObjectNode report = Json.object();
        report.put("green", result.success());
        report.put("commit", commit);
        report.put("summary", result.summary());
        report.set("failures", Json.valueToTree(result.failures()));
        return AgentResult.succeeded(List.of(new ProducedArtifact("validation-report", report)));
    }
}
