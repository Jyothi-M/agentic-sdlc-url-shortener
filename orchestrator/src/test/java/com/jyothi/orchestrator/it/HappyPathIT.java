package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.jyothi.orchestrator.agent.fake.FakeAgentScripts.Invocation;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.DecisionRecord;
import com.jyothi.orchestrator.artifact.DecisionService;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.run.AwaitingKind;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** R1, R4, R5, R6 (low impact), R15: a whole run with fake agents, from requirement to a PR ready for review. */
class HappyPathIT extends EngineITBase {

    @Test
    void lowImpactRunSkipsDesignApprovalAndEndsWithAReadyPr() throws Exception {
        UUID id = start("Links should be able to expire");

        RunView waiting = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(stage(waiting, "design-approval").state()).isEqualTo(StageState.SKIPPED);
        assertThat(waiting.pendingCheckpoint().stageId()).isEqualTo("final-approval");
        assertThat(waiting.pendingCheckpoint().type()).isEqualTo(AwaitingKind.APPROVAL);
        assertThat(waiting.pullRequestUrl()).isNotNull();
        assertThat(decisions.all(id)).anyMatch(d -> d.type() == DecisionType.AUTO_SKIP && d.stageId().equals("design-approval"));

        approve(id, "final-approval");
        RunView done = settleTo(id, RunState.SUCCEEDED);
        assertThat(current(done)).allMatch(s -> s.state() == StageState.SUCCEEDED || s.state() == StageState.SKIPPED);
        assertThat(done.finishedAt()).isNotNull();
        assertThat(workspace.log()).anyMatch(l -> l.startsWith("pr:open:")).anyMatch(l -> l.startsWith("pr:ready:"));
        assertThat(workspace.log()).noneMatch(l -> l.contains("merge:") && l.contains("main"));

        // workflow pinned: every stage ran in topological order exactly once
        assertThat(scripts.invocations().stream().map(Invocation::stageId).toList())
                .containsSubsequence("intake", "ambiguity-check", "impact-analysis", "design", "implementation", "release-readiness");
        assertThat(audit.verify(id).valid()).isTrue();
        assertThat(Files.readString(Path.of("target/test-runs", id + ".md")))
                .contains("```mermaid", "class final_approval SUCCEEDED", done.auditHeadHash());
    }

    @Test
    void implementationSeesTheLatestApprovedDesignVersion() {
        UUID id = start("Add custom aliases");
        settleTo(id, RunState.AWAITING_APPROVAL);
        ArtifactRef design = artifacts.latest(id, "design-doc").orElseThrow();
        Invocation impl = scripts.invocations("implementation").get(0);
        assertThat(impl.artifacts()).containsEntry("design-doc", design.version())
                .containsKeys("requirement", "requirement-spec", "impact-report")
                .doesNotContainKeys("tests-change-set", "merge-result");
    }

    @Test
    void lineageWalksFromThePullRequestBackToTheRequirement() {
        UUID id = start("Track click counts");
        settleTo(id, RunState.AWAITING_APPROVAL);
        ArtifactRef pr = artifacts.latest(id, "pull-request").orElseThrow();
        DecisionService.Lineage lineage = decisions.lineage(id, pr.id());
        Map<Long, String> keys = artifacts.all(id).stream().collect(Collectors.toMap(ArtifactRef::id, ArtifactRef::key));
        List<String> reached = lineage.artifactIds().stream().map(keys::get).toList();
        assertThat(reached).contains("pull-request", "merge-result", "implementation-change-set", "design-doc",
                "impact-report", "requirement-spec", "requirement");
        List<DecisionRecord> chain = decisions.all(id).stream().filter(d -> lineage.decisionIds().contains(d.id())).toList();
        assertThat(chain).extracting(DecisionRecord::actor).contains("agent:claude-code", "agent:claude-code-analysis");
    }
}
