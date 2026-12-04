package com.jyothi.orchestrator.agent.builtin;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.AfterAction;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.PrePushCheck;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workspace.PullRequestInfo;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@code builtin:open-draft-pr}: re-checks the guardrails on the whole run diff, pushes the merged commit to the
 * run branch and opens a <em>draft</em> PR (idempotent). Writes the {@code pull-request} artifact. Never merges.
 */
@Component
public class OpenDraftPrAction implements AfterAction {

    private final Workspace workspace;
    private final PrePushCheck prePushCheck;

    public OpenDraftPrAction(Workspace workspace, PrePushCheck prePushCheck) {
        this.workspace = workspace;
        this.prePushCheck = prePushCheck;
    }

    @Override
    public String name() {
        return "builtin:open-draft-pr";
    }

    @Override
    public AgentResult run(StageContext context, List<ProducedArtifact> produced) {
        String commit = context.artifact("merge-result").map(m -> m.content().path("commit").asText(null)).orElse(null);
        if (commit == null) {
            return AgentResult.failed("no merged commit to push", false);
        }
        List<String> violations = prePushCheck.violations(context.runId(), context.baseRef(), commit);
        if (!violations.isEmpty()) {
            return AgentResult.failed("pre-push policy check failed: " + violations, false);
        }
        StringBuilder body = new StringBuilder("Automated change for run `").append(context.runId()).append("`.\n\n")
                .append("Requirement: ").append(context.requirement()).append("\n\n");
        for (ProducedArtifact a : produced) {
            body.append("## ").append(a.key()).append("\n\n```json\n").append(Json.canonical(a.content())).append("\n```\n\n");
        }
        body.append("Audit head hash at push: `").append(context.auditHeadHash()).append("`. Merging stays human.\n");
        String title = "sdlc: " + firstLine(context.requirement());
        PullRequestInfo pr = workspace.pushAndOpenDraftPr(context.runId(), context.branch(), commit, title, body.toString());
        ObjectNode content = Json.object();
        content.put("number", pr.number());
        content.put("url", pr.url());
        content.put("branch", pr.branch());
        content.put("draft", pr.draft());
        content.put("commit", commit);
        content.put("state", "open");
        return AgentResult.succeeded(List.of(new ProducedArtifact("pull-request", content)));
    }

    private static String firstLine(String text) {
        String line = text.strip().lines().findFirst().orElse("");
        return line.length() > 60 ? line.substring(0, 60) + "…" : line;
    }
}
