package com.jyothi.orchestrator.agent.fake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.ProducedDecision;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.agent.Usage;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A deterministic, scriptable stand-in for the headless Claude Code agents. Without a script it succeeds with
 * plausible default artifacts per stage (and file edits for writing stages); see {@link FakeScript} for
 * failing N times, asking clarifications, flagging high impact, producing artifacts, and being slow.
 */
public class FakeAgent implements Agent {

    private final String name;
    private final FakeAgentScripts scripts;
    private final Workspace workspace;
    private final AppClock clock;

    public FakeAgent(String name, FakeAgentScripts scripts, Workspace workspace, AppClock clock) {
        this.name = name;
        this.scripts = scripts;
        this.workspace = workspace;
        this.clock = clock;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public AgentResult execute(StageContext ctx) throws InterruptedException {
        String stageId = ctx.stage().id();
        FakeScript script = scripts.find(stageId, name);
        int call = script.calls.incrementAndGet();
        Map<String, Integer> seen = new TreeMap<>();
        ctx.artifacts().forEach((k, v) -> seen.put(k, v.version()));
        scripts.record(new FakeAgentScripts.Invocation(stageId, name, ctx.generation(), ctx.attempt(), ctx.fallback(),
                seen, ctx.feedback()));
        scripts.started();
        try {
            script.enter();
            if (script.takes != null) {
                clock.advance(script.takes);
            }
            if (script.alwaysFail || call <= script.failTimes) {
                return AgentResult.failed(script.failureReason + " (call " + call + ")", script.retryable);
            }
            List<String> questions = script.questionsCopy();
            if (!questions.isEmpty() && ctx.artifact("clarifications").isEmpty()) {
                ObjectNode report = Json.object();
                ArrayNode open = report.putArray("openQuestions");
                for (int i = 0; i < questions.size(); i++) {
                    open.addObject().put("id", "q" + (i + 1)).put("text", questions.get(i));
                }
                return new AgentResult(AgentResult.Status.NEEDS_HUMAN, false, null,
                        List.of(new ProducedArtifact("ambiguity-report", report)), List.of(), false, null, usage(ctx));
            }
            Map<String, JsonNode> outputs = new LinkedHashMap<>(defaults(ctx));
            outputs.putAll(script.artifacts);
            outputs.keySet().removeAll(script.omitted);
            if (call == 1) {
                outputs.keySet().removeAll(script.omittedOnce);
            }
            if (ctx.workspace() != null) {
                defaultFiles(ctx).forEach((path, content) -> workspace.writeFile(ctx.workspace(), path, content));
                script.files.forEach((path, content) -> workspace.writeFile(ctx.workspace(), path, content));
            }
            List<ProducedArtifact> produced = new ArrayList<>();
            outputs.forEach((k, v) -> produced.add(new ProducedArtifact(k, v)));
            List<ProducedDecision> decisions = stageId.equals("design")
                    ? List.of(new ProducedDecision(DecisionType.DESIGN_CHOICE, "fake design choice", "scripted"))
                    : List.of();
            AgentResult result = new AgentResult(AgentResult.Status.SUCCEEDED, false, null, produced, decisions,
                    false, null, usage(ctx));
            return script.highImpactReason == null ? result : result.withHighImpact(script.highImpactReason);
        } finally {
            scripts.finished();
        }
    }

    private Usage usage(StageContext ctx) {
        return new Usage("fake", 100, 50, Json.sha256(name + ctx.stage().id() + ctx.generation() + ctx.attempt()));
    }

    private static Map<String, JsonNode> defaults(StageContext ctx) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        switch (ctx.stage().id()) {
            case "intake" -> out.put("requirement-spec", Json.object()
                    .put("summary", ctx.requirement())
                    .set("acceptanceCriteria", Json.array().add("behaviour is covered by tests")));
            case "ambiguity-check" -> {
                ObjectNode report = Json.object();
                report.putArray("openQuestions");
                out.put("ambiguity-report", report);
            }
            case "impact-analysis" -> {
                ObjectNode report = Json.object();
                report.putObject("highImpact").put("schemaMigration", false).put("security", false).put("newDependency", false);
                report.put("rationale", "small, additive change");
                report.putArray("declaredDependencies");
                out.put("impact-report", report);
            }
            case "design" -> out.put("design-doc", Json.object()
                    .put("markdown", "# Design\n\nGeneration " + ctx.generation() + ", feedback items: " + ctx.feedback().size()));
            case "release-readiness" -> {
                out.put("release-checklist", Json.object().set("items", Json.array().add("tests green").add("docs updated")));
                out.put("risk-summary", Json.object().put("risk", "low"));
            }
            default -> { }
        }
        return out;
    }

    private static Map<String, String> defaultFiles(StageContext ctx) {
        String stamp = "gen " + ctx.generation() + " attempt " + ctx.attempt();
        return switch (ctx.stage().id()) {
            case "implementation" -> Map.of("service/src/main/java/com/jyothi/shortener/Feature.java",
                    "class Feature { /* " + stamp + " */ }\n");
            case "tests" -> Map.of("service/src/test/java/com/jyothi/shortener/FeatureTest.java",
                    "class FeatureTest { /* " + stamp + " */ }\n");
            case "docs" -> Map.of("service/docs/feature.md", "# Feature\n\n" + stamp + "\n");
            default -> Map.of();
        };
    }
}
