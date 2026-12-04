package com.jyothi.orchestrator.report;

import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.DecisionRecord;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.audit.AuditEvent;
import com.jyothi.orchestrator.run.RunViews.AttemptView;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.StageState;
import java.time.Duration;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Renders a run report (docs/ARCHITECTURE.md §16) as Markdown. Pure: same data, same text. */
public final class RunReportRenderer {

    private static final Map<StageState, String> COLOURS = new LinkedHashMap<>();
    private static final Set<DecisionType> HUMAN = EnumSet.of(DecisionType.APPROVAL, DecisionType.REJECTION,
            DecisionType.CLARIFICATION, DecisionType.STOP);

    static {
        COLOURS.put(StageState.PENDING, "fill:#eeeeee,stroke:#999999");
        COLOURS.put(StageState.READY, "fill:#e8f4fd,stroke:#2b7bb9");
        COLOURS.put(StageState.RUNNING, "fill:#cfe8ff,stroke:#1f6feb");
        COLOURS.put(StageState.AWAITING_APPROVAL, "fill:#fff3cd,stroke:#b58900");
        COLOURS.put(StageState.SUCCEEDED, "fill:#d4edda,stroke:#2e7d32");
        COLOURS.put(StageState.SKIPPED, "fill:#f5f5f5,stroke:#9e9e9e,stroke-dasharray:4");
        COLOURS.put(StageState.FAILED, "fill:#f8d7da,stroke:#c62828");
        COLOURS.put(StageState.INVALIDATED, "fill:#f5f5f5,stroke:#9e9e9e");
        COLOURS.put(StageState.ROLLED_BACK, "fill:#e2d9f3,stroke:#6f42c1");
    }

    private RunReportRenderer() {}

    public static String render(ReportData data) {
        RunView run = data.run();
        StringBuilder md = new StringBuilder();
        md.append("# Run ").append(run.id()).append("\n\n");
        md.append("| | |\n|---|---|\n");
        row(md, "Requirement", run.requirement().replace("\n", " "));
        row(md, "Status", "**" + run.state() + "**" + (run.stateReason() == null ? "" : " (" + run.stateReason() + ")"));
        row(md, "Workflow", run.workflowName() + " v" + run.workflowVersion());
        row(md, "Base ref / branch", "`" + run.baseRef() + "` / `" + run.branch() + "`");
        row(md, "Pull request", run.pullRequestUrl() == null ? "none" : run.pullRequestUrl());
        row(md, "Created / finished", run.createdAt() + " / " + (run.finishedAt() == null ? "–" : run.finishedAt()));
        row(md, "Audit head", "`" + run.auditHeadHash() + "` (" + run.auditEventCount() + " events)");
        md.append('\n');

        Map<String, StageView> latest = run.stages().stream()
                .collect(Collectors.toMap(StageView::stageId, Function.identity(), (a, b) -> b.generation() >= a.generation() ? b : a,
                        LinkedHashMap::new));
        md.append("## DAG\n\n```mermaid\nflowchart TD\n");
        latest.values().forEach(s -> md.append("    ").append(node(s.stageId())).append("[\"").append(s.stageId())
                .append("<br/>").append(s.state()).append(s.generation() > 1 ? " · gen " + s.generation() : "").append("\"]\n"));
        latest.values().forEach(s -> s.dependsOn().forEach(d ->
                md.append("    ").append(node(d)).append(" --> ").append(node(s.stageId())).append('\n')));
        COLOURS.forEach((state, style) -> md.append("    classDef ").append(state).append(' ').append(style).append('\n'));
        latest.values().forEach(s -> md.append("    class ").append(node(s.stageId())).append(' ').append(s.state()).append('\n'));
        md.append("```\n\n");

        md.append("## Stages\n\n| Stage | Gen | State | Attempts | Agent | Duration |\n|---|---|---|---|---|---|\n");
        for (StageView s : run.stages()) {
            String attempts = s.attempts().stream().map(a -> "#" + a.attempt() + " " + a.outcome()
                    + (a.fallback() ? " (fallback)" : "") + (a.failureReason() == null ? "" : ": " + cell(a.failureReason())))
                    .collect(Collectors.joining("<br/>"));
            md.append("| ").append(s.stageId()).append(" | ").append(s.generation()).append(" | ").append(s.state())
                    .append(" | ").append(attempts.isEmpty() ? "–" : attempts).append(" | ").append(s.agent()).append(" | ")
                    .append(s.durationMs() == null ? "–" : Duration.ofMillis(s.durationMs())).append(" |\n");
        }
        md.append('\n');

        Map<Long, ArtifactRef> byId = data.artifacts().stream().collect(Collectors.toMap(ArtifactRef::id, Function.identity()));
        md.append("## Decisions and lineage\n\n| # | Type | Actor | Summary | Inputs → outputs |\n|---|---|---|---|---|\n");
        for (DecisionRecord d : data.decisions()) {
            md.append("| ").append(d.id()).append(" | ").append(d.type()).append(" | ").append(d.actor()).append(" | ")
                    .append(cell(d.summary())).append(" | ").append(labels(d.inputs(), byId)).append(" → ")
                    .append(labels(d.outputs(), byId)).append(" |\n");
        }
        md.append("\nArtifact versions:\n\n");
        for (ArtifactRef a : data.artifacts()) {
            md.append("- `").append(a.label()).append("` sha256 `").append(a.sha256(), 0, 12).append("…` by ")
                    .append(a.actor()).append(a.supersedes() == null ? "" : ", supersedes "
                            + (byId.containsKey(a.supersedes()) ? byId.get(a.supersedes()).label() : "#" + a.supersedes()))
                    .append('\n');
        }

        md.append("\n## Approvals and clarifications\n\n");
        List<DecisionRecord> human = data.decisions().stream().filter(d -> HUMAN.contains(d.type())).toList();
        if (human.isEmpty()) {
            md.append("None.\n");
        }
        human.forEach(d -> md.append("- ").append(d.createdAt()).append(" **").append(d.type()).append("** by ")
                .append(d.actor()).append(d.stageId() == null ? "" : " at " + d.stageId() + " gen " + d.generation())
                .append(d.rationale() == null ? "" : ": " + d.rationale().replace("\n", " ")).append('\n'));

        md.append("\n## Policy findings\n\n");
        List<String> findings = run.stages().stream().flatMap(s -> s.attempts().stream()
                .filter(a -> a.findings() != null && !a.findings().isEmpty())
                .map(a -> s.stageId() + " gen " + s.generation() + " attempt " + a.attempt() + ": " + findingText(a)))
                .toList();
        if (findings.isEmpty()) {
            md.append("None.\n");
        }
        findings.forEach(f -> md.append("- ").append(f).append('\n'));

        md.append("\n## Metrics\n\n");
        long attempts = run.stages().stream().mapToLong(s -> s.attempts().size()).sum();
        long fallbacks = run.stages().stream().flatMap(s -> s.attempts().stream()).filter(AttemptView::fallback).count();
        long compensations = data.decisions().stream().filter(d -> d.type() == DecisionType.ROLLBACK).count();
        md.append("- attempts: ").append(attempts).append(", retries: ").append(run.budgets().get("retries").used())
                .append(", fallbacks: ").append(fallbacks).append(", re-plans: ").append(run.budgets().get("replans").used())
                .append(", compensations: ").append(compensations).append('\n');
        md.append("- agent calls: ").append(run.budgets().get("agentCalls").used()).append(" / ")
                .append(run.budgets().get("agentCalls").max()).append('\n');
        md.append("- active time: ").append(Duration.ofSeconds(run.budgets().get("wallTime").used().longValue()))
                .append(", human wait: ").append(Duration.ofMillis(run.humanWaitMs())).append('\n');

        md.append("\n## Clean-up\n\n").append(run.cleanupRequired()
                ? "**Clean-up required:** a compensation failed. Check the branch `" + run.branch()
                        + "`, the pull request and the worktrees for this run.\n"
                : "Nothing left behind.\n");

        md.append("\n## Audit trail\n\nChain: ").append(data.verification().valid() ? "**valid**" : "**INVALID** at seq "
                + data.verification().firstInvalidSeq() + " (" + data.verification().reason() + ")")
                .append(", head `").append(run.auditHeadHash()).append("`\n\n| Seq | Time | Actor | Type | Stage | Hash |\n|---|---|---|---|---|---|\n");
        for (AuditEvent e : data.audit()) {
            md.append("| ").append(e.seq()).append(" | ").append(e.occurredAt()).append(" | ").append(e.actor()).append(" | ")
                    .append(e.type()).append(" | ").append(e.stageId() == null ? "" : e.stageId() + " g" + e.generation())
                    .append(" | `").append(e.hash(), 0, 12).append("` |\n");
        }
        return md.toString();
    }

    private static String findingText(AttemptView a) {
        StringBuilder sb = new StringBuilder();
        a.findings().forEach(f -> sb.append(f.path("rule").asText()).append(f.hasNonNull("location")
                ? " @ " + f.path("location").asText() : "").append("; "));
        return cell(sb.toString());
    }

    private static String labels(List<Long> ids, Map<Long, ArtifactRef> byId) {
        return ids.isEmpty() ? "–" : ids.stream().map(id -> byId.containsKey(id) ? byId.get(id).label() : "#" + id)
                .collect(Collectors.joining(", "));
    }

    private static void row(StringBuilder md, String key, String value) {
        md.append("| ").append(key).append(" | ").append(cell(value)).append(" |\n");
    }

    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }

    static String node(String stageId) {
        return stageId.replace('-', '_');
    }
}
