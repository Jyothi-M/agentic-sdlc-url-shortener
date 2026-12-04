package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jyothi.orchestrator.OrchestratorApplication;
import com.jyothi.orchestrator.agent.fake.FakeAgentScripts;
import com.jyothi.orchestrator.agent.fake.FakeScript;
import com.jyothi.orchestrator.approval.ApprovalService;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.run.AttemptOutcome;
import com.jyothi.orchestrator.run.RunEngine;
import com.jyothi.orchestrator.run.RunQueries;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.AttemptView;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.StageScheduler;
import com.jyothi.orchestrator.run.StageState;
import java.time.Duration;
import java.util.Comparator;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

/** R16: the application is stopped mid-stage and started again; the run resumes from persisted state and completes. */
class RestartIT {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private static ConfigurableApplicationContext boot() {
        return new SpringApplicationBuilder(OrchestratorApplication.class)
                .web(WebApplicationType.NONE)
                .run(   // command-line arguments, so they win over application.yml
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--app.scheduler.polling-enabled=false",
                        "--app.scheduler.backoff-jitter=0",
                        "--app.clock.fixed-at=2026-06-01T00:00:00Z",
                        "--app.reports.dir=target/test-runs");
    }

    @Test
    void runResumesAfterARestartMidStage() throws Exception {
        POSTGRES.start();
        UUID id;
        try (ConfigurableApplicationContext first = boot()) {
            FakeScript impl = first.getBean(FakeAgentScripts.class).script("implementation").block();
            id = first.getBean(RunEngine.class).createRun("Links should be able to expire", "human:tester", null);
            assertThat(impl.awaitEntered(30)).isTrue();
            assertThat(stage(first.getBean(RunQueries.class).view(id), "implementation").state()).isEqualTo(StageState.RUNNING);
        } // "crash": the worker is interrupted mid-attempt; nothing records its outcome

        try (ConfigurableApplicationContext second = boot()) {
            RunEngine engine = second.getBean(RunEngine.class);
            RunQueries queries = second.getBean(RunQueries.class);
            StageScheduler scheduler = second.getBean(StageScheduler.class);
            AppClock clock = second.getBean(AppClock.class);

            RunView recovered = queries.view(id);
            StageView impl = stage(recovered, "implementation");
            assertThat(impl.state()).isEqualTo(StageState.READY); // interrupted attempt failed, retry scheduled
            assertThat(impl.attempts().get(0).failureReason()).contains("interrupted");

            clock.set(impl.notBefore());
            engine.tick(id);
            await().atMost(Duration.ofSeconds(30)).until(() -> scheduler.isIdle()
                    && queries.view(id).state() == RunState.AWAITING_APPROVAL);
            second.getBean(ApprovalService.class).approve(id, "final-approval", "human:alice", "ok", null, null);
            await().atMost(Duration.ofSeconds(30)).until(() -> queries.view(id).state() == RunState.SUCCEEDED);

            assertThat(stage(queries.view(id), "implementation").attempts()).extracting(AttemptView::outcome)
                    .containsExactly(AttemptOutcome.FAILED, AttemptOutcome.SUCCEEDED);
            assertThat(stage(queries.view(id), "intake").attempts()).hasSize(1); // finished work was not redone
        }
    }

    private static StageView stage(RunView run, String stageId) {
        return run.stages().stream().filter(s -> s.stageId().equals(stageId))
                .max(Comparator.comparingInt(StageView::generation)).orElseThrow();
    }
}
