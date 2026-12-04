package com.jyothi.orchestrator.policy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.gate.Finding;
import com.jyothi.orchestrator.workspace.Diff;
import com.jyothi.orchestrator.workspace.Workspace;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * {@code builtin:policy-scan}: read-only scan of the whole implementation diff against every guardrail. Writes a
 * {@code policy-report}; hard violations fail the {@code policy:no-violations} gate. A new dependency the impact
 * report didn't declare marks the result high impact, so the stage waits for a human.
 */
@Component
public class PolicyScanAgent implements Agent {

    private final Workspace workspace;
    private final PolicyService policies;

    PolicyScanAgent(Workspace workspace, PolicyService policies) {
        this.workspace = workspace;
        this.policies = policies;
    }

    @Override
    public String name() {
        return "builtin:policy-scan";
    }

    @Override
    public AgentResult execute(StageContext context) {
        Optional<ArtifactRef> changeSet = context.artifacts().values().stream()
                .filter(a -> a.key().endsWith("-change-set")).findFirst();
        if (changeSet.isEmpty()) {
            return AgentResult.failed("no change-set to scan", false);
        }
        String base = changeSet.get().content().path("baseCommit").asText();
        String head = changeSet.get().content().path("commit").asText();
        Diff diff = workspace.diff(base, head);
        Set<String> declared = new LinkedHashSet<>(context.artifact("impact-report")
                .map(r -> Json.strings(r.content().path("declaredDependencies"))).orElse(List.of()));
        PolicyInput input = policies.input(diff, base, head, context.baseRef(), List.of(), declared);
        List<Finding> all = policies.evaluate(input, false);
        Set<String> hardRules = new LinkedHashSet<>();
        PolicyService.POLICIES.stream().filter(Policy::hard).forEach(p -> hardRules.add(p.name()));
        List<String> added = NewDependencies.added(input);
        List<String> undeclared = NewDependencies.undeclared(input);

        ObjectNode report = Json.object();
        report.put("scanned", base + ".." + head);
        report.set("violations", Json.valueToTree(all.stream().filter(f -> hardRules.contains(f.rule())).toList()));
        report.set("warnings", Json.valueToTree(all.stream().filter(f -> !hardRules.contains(f.rule())).toList()));
        report.set("newDependencies", Json.valueToTree(added));
        report.set("undeclaredDependencies", Json.valueToTree(undeclared));
        AgentResult result = AgentResult.succeeded(List.of(new ProducedArtifact("policy-report", report)));
        return undeclared.isEmpty() ? result
                : result.withHighImpact("new dependencies not declared in the impact report: " + undeclared);
    }
}
