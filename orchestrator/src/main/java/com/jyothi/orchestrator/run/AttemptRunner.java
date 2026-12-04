package com.jyothi.orchestrator.run;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.AfterAction;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentRegistry;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.agent.Usage;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.gate.GateContext;
import com.jyothi.orchestrator.gate.GateRegistry;
import com.jyothi.orchestrator.gate.GateResult;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.FileChange;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Runs one attempt, outside any transaction: entry gates → agent → (writing stages) commit + change-set →
 * after-agent action → exit gates. Any failure in the sequence fails the attempt. Throws
 * {@link InterruptedException} when cancelled.
 */
@Component
class AttemptRunner {

    private final AgentRegistry agents;
    private final GateRegistry gates;
    private final Workspace workspace;

    AttemptRunner(AgentRegistry agents, GateRegistry gates, Workspace workspace) {
        this.agents = agents;
        this.gates = gates;
        this.workspace = workspace;
    }

    /** What the engine prepared for the attempt, read in a short transaction. */
    record Prepared(StageContext context, Map<String, String> stageStates) {}

    AttemptResult run(Prepared prepared) throws InterruptedException {
        StageContext ctx = prepared.context();
        StageDefinition stage = ctx.stage();
        List<AttemptResult.GateRecord> records = new ArrayList<>();

        GateContext entry = new GateContext(ctx.runId(), stage, ctx.artifacts(), prepared.stageStates(), ctx.workspace(),
                null, null, ctx.baseRef());
        AttemptResult failed = gates(stage.entryGates(), "entry", entry, records, List.of(), Usage.NONE);
        if (failed != null) {
            return failed;
        }

        AgentResult result = AgentResult.succeeded(List.of());
        if (stage.hasAgent()) {
            Agent agent = agents.agent(ctx.agent())
                    .orElseThrow(() -> new IllegalStateException("agent " + ctx.agent() + " is not registered"));
            result = agent.execute(ctx);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("attempt cancelled");
        }
        if (result.status() == AgentResult.Status.FAILED) {
            return AttemptResult.failed(result.failureReason(), result.retryable(), false, List.of(), records,
                    result.artifacts(), result.usage());
        }

        List<ProducedArtifact> produced = new ArrayList<>(result.artifacts());
        String headRef = null;
        Supplier<Diff> diff = null;
        boolean needsHuman = result.status() == AgentResult.Status.NEEDS_HUMAN;
        if (ctx.workspace() != null && !needsHuman) {
            Diff changes = workspace.diff(ctx.workspace());
            String base = ctx.workspace().baseRef();
            String commit = workspace.commit(ctx.workspace(), "sdlc " + ctx.runId() + ": " + stage.id()
                    + " gen " + ctx.generation() + " attempt " + ctx.attempt());
            produced.add(new ProducedArtifact(stage.changeSetKey(), changeSet(base, commit, changes)));
            headRef = commit;
            String head = commit;
            diff = () -> workspace.diff(base, head);
        }
        if (stage.afterAgent() != null && !needsHuman) {
            AfterAction action = agents.afterAction(stage.afterAgent())
                    .orElseThrow(() -> new IllegalStateException("after-agent action " + stage.afterAgent() + " is not registered"));
            AgentResult after = action.run(ctx, List.copyOf(produced));
            if (after.status() == AgentResult.Status.FAILED) {
                return AttemptResult.failed(stage.afterAgent() + ": " + after.failureReason(), after.retryable(), false,
                        List.of(), records, produced, result.usage());
            }
            produced.addAll(after.artifacts());
        }

        Map<String, ArtifactRef> withOutputs = new LinkedHashMap<>(ctx.artifacts());
        for (ProducedArtifact p : produced) {
            withOutputs.put(p.key(), new ArtifactRef(-1, ctx.runId(), p.key(), 0, null, p.content(), stage.id(),
                    ctx.generation(), null, null, null, null));
        }
        GateContext exit = new GateContext(ctx.runId(), stage, withOutputs, prepared.stageStates(), ctx.workspace(),
                diff, headRef, ctx.baseRef());
        failed = gates(stage.exitGates(), "exit", exit, records, produced, result.usage());
        if (failed != null) {
            return failed;
        }
        return new AttemptResult(needsHuman ? AttemptResult.Status.NEEDS_HUMAN : AttemptResult.Status.SUCCEEDED,
                false, false, null, List.of(), records, produced, result.decisions(), result.highImpact(),
                result.highImpactReason(), result.usage());
    }

    /** Evaluates all gates of a phase (so every finding is reported); returns a failure, or null if all passed. */
    private AttemptResult gates(List<String> names, String phase, GateContext ctx, List<AttemptResult.GateRecord> records,
                                List<ProducedArtifact> produced, Usage usage) {
        List<Finding> findings = new ArrayList<>();
        List<String> failedGates = new ArrayList<>();
        boolean hard = false;
        for (String name : names) {
            GateResult r;
            try {
                r = gates.evaluate(name, ctx);
            } catch (RuntimeException e) {
                r = GateResult.fail(name, "gate error: " + e.getMessage());
            }
            records.add(new AttemptResult.GateRecord(name, phase, r.passed(), r.hard(), r.findings()));
            if (!r.passed()) {
                failedGates.add(name);
                findings.addAll(r.findings());
                hard |= r.hard();
            }
        }
        if (failedGates.isEmpty()) {
            return null;
        }
        return AttemptResult.failed(phase + " gate(s) failed: " + failedGates, true, hard, findings, records, produced, usage);
    }

    private static ObjectNode changeSet(String base, String commit, Diff diff) {
        ObjectNode cs = Json.object();
        cs.put("baseCommit", base);
        cs.put("commit", commit);
        cs.put("added", diff.addedLines());
        cs.put("deleted", diff.deletedLines());
        var files = cs.putArray("files");
        for (FileChange c : diff.changes()) {
            files.addObject().put("path", c.path()).put("type", c.type().name());
        }
        cs.put("patchSha256", Json.sha256(Json.write(diff)));
        return cs;
    }
}
