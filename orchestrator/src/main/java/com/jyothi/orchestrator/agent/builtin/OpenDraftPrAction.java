package com.jyothi.orchestrator.agent.builtin;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.AfterAction;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.PrePushCheck;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.common.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Comparator;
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
    private final String runReportUrl;

    public OpenDraftPrAction(Workspace workspace, PrePushCheck prePushCheck, AppProperties props) {
        this.workspace = workspace;
        this.prePushCheck = prePushCheck;
        this.runReportUrl = props.workspace().github().runReportUrl();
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
        String body = body(context, produced, commit);
        String title = "sdlc: " + firstLine(context.requirement());
        PullRequestInfo pr = workspace.pushAndOpenDraftPr(context.runId(), context.branch(), commit, title, body);
        ObjectNode content = Json.object();
        content.put("number", pr.number());
        content.put("url", pr.url());
        content.put("branch", pr.branch());
        content.put("draft", pr.draft());
        content.put("commit", commit);
        content.put("state", "open");
        return AgentResult.succeeded(List.of(new ProducedArtifact("pull-request", content)));
    }

    /** Release checklist, risk summary, lineage summary and a link to the run report. Never secrets: artifacts only. */
    String body(StageContext context, List<ProducedArtifact> produced, String commit) {
        StringBuilder b = new StringBuilder();
        b.append("Automated change for run `").append(context.runId()).append("`. **Draft**: a human reviews and merges.\n\n");
        b.append("## Requirement\n\n").append(quote(context.requirement())).append("\n\n");
        JsonNode checklist = find(produced, "release-checklist");
        b.append("## Release checklist\n\n");
        if (checklist != null && checklist.path("items").isArray() && !checklist.path("items").isEmpty()) {
            for (JsonNode item : checklist.path("items")) {
                boolean done = item.isObject() && item.path("done").asBoolean(false);
                String text = item.isObject() ? item.path("text").asText(item.toString()) : item.asText();
                b.append("- [").append(done ? "x" : " ").append("] ").append(oneLine(text)).append('\n');
            }
        } else {
            b.append("_none produced_\n");
        }
        JsonNode risk = find(produced, "risk-summary");
        b.append("\n## Risk summary\n\n");
        if (risk != null) {
            b.append("**Risk:** ").append(oneLine(risk.path("risk").asText("unknown"))).append("\n\n");
            if (risk.hasNonNull("summary")) {
                b.append(risk.path("summary").asText()).append("\n\n");
            }
            for (JsonNode r : risk.path("risks")) {
                b.append("- ").append(oneLine(r.isObject() ? r.path("text").asText(r.toString()) : r.asText())).append('\n');
            }
        } else {
            b.append("_none produced_\n");
        }
        context.artifact("impact-report").ifPresent(impact -> {
            b.append("\n**High impact flags:** ");
            List<String> flags = new java.util.ArrayList<>();
            impact.content().path("highImpact").fields().forEachRemaining(f -> flags.add(f.getKey() + "=" + f.getValue().asText()));
            b.append(String.join(", ", flags)).append('\n');
        });
        b.append("\n## Lineage\n\n| Artifact | Produced by | SHA-256 |\n|---|---|---|\n");
        context.artifacts().values().stream()
                .sorted(Comparator.comparing(ArtifactRef::createdAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(ArtifactRef::key))
                .forEach(a -> b.append("| ").append(a.label()).append(" | ")
                        .append(a.producedByStage() != null ? a.producedByStage() + " (gen " + a.generation() + ")"
                                : a.actor() == null ? "" : a.actor())
                        .append(" | `").append(a.sha256() == null ? "" : a.sha256().substring(0, Math.min(12, a.sha256().length())))
                        .append("` |\n"));
        b.append("\nHead commit `").append(commit).append("`, branched from `").append(context.baseRef()).append("`.\n\n");
        b.append("Run report: ").append(runReportUrl.replace("{runId}", context.runId().toString())).append("\n\n");
        b.append("Audit head hash at push: `").append(context.auditHeadHash()).append("`. Merging stays human.\n");
        return b.toString();
    }

    private static JsonNode find(List<ProducedArtifact> produced, String key) {
        return produced.stream().filter(a -> a.key().equals(key)).map(ProducedArtifact::content).findFirst().orElse(null);
    }

    private static String quote(String text) {
        return text.strip().lines().map(l -> "> " + l).collect(java.util.stream.Collectors.joining("\n"));
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

    private static String firstLine(String text) {
        String line = text.strip().lines().findFirst().orElse("");
        return line.length() > 60 ? line.substring(0, 60) + "…" : line;
    }
}
