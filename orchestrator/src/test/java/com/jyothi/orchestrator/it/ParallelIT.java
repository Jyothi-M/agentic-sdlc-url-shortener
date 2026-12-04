package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jyothi.orchestrator.agent.fake.FakeScript;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.StageState;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R3: tests ∥ docs ∥ policy-scan run concurrently in their own worktrees; join waits for the slowest. */
class ParallelIT extends EngineITBase {

    @Test
    void parallelStagesOverlapAndTheJoinWaitsForTheSlowest() throws Exception {
        FakeScript tests = scripts.script("tests").block();
        FakeScript docs = scripts.script("docs").block();
        UUID id = start("Links should be able to expire");

        assertThat(tests.awaitEntered(30)).isTrue();
        assertThat(docs.awaitEntered(30)).isTrue();
        // both agents are inside execute() at the same time; the read-only scan has finished meanwhile
        assertThat(scripts.running()).isEqualTo(2);
        await().atMost(Duration.ofSeconds(30)).until(() -> stage(queries.view(id), "policy-scan").state() == StageState.SUCCEEDED);
        RunView mid = queries.view(id);
        assertThat(stage(mid, "tests").state()).isEqualTo(StageState.RUNNING);
        assertThat(stage(mid, "docs").state()).isEqualTo(StageState.RUNNING);
        assertThat(stage(mid, "join").state()).isEqualTo(StageState.PENDING);

        tests.release();
        await().atMost(Duration.ofSeconds(30)).until(() -> stage(queries.view(id), "tests").state() == StageState.SUCCEEDED);
        assertThat(stage(queries.view(id), "join").state()).isEqualTo(StageState.PENDING);

        docs.release();
        RunView done = settleTo(id, RunState.AWAITING_APPROVAL);
        assertThat(scripts.maxConcurrent()).isGreaterThanOrEqualTo(2);
        assertThat(stage(done, "join").startedAt()).isAfterOrEqualTo(stage(done, "docs").finishedAt());
        assertThat(stage(done, "join").startedAt()).isAfterOrEqualTo(stage(done, "tests").finishedAt());
        // the join merged both branches in a fixed order: tests, then docs
        String merge = workspace.log().stream().filter(l -> l.startsWith("merge:")).findFirst().orElseThrow();
        var testsCommit = artifacts.latest(id, "tests-change-set").orElseThrow().content().path("commit").asText();
        var docsCommit = artifacts.latest(id, "docs-change-set").orElseThrow().content().path("commit").asText();
        assertThat(merge).endsWith(testsCommit + "," + docsCommit);
    }
}
