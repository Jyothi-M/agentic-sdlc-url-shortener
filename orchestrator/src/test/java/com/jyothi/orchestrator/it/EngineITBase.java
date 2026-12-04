package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import com.jyothi.orchestrator.agent.fake.FakeAgentScripts;
import com.jyothi.orchestrator.approval.ApprovalService;
import com.jyothi.orchestrator.artifact.ArtifactService;
import com.jyothi.orchestrator.artifact.DecisionService;
import com.jyothi.orchestrator.audit.AuditLog;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.run.RunEngine;
import com.jyothi.orchestrator.run.RunQueries;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.StageScheduler;
import com.jyothi.orchestrator.run.StageState;
import com.jyothi.orchestrator.workspace.fake.FakeWorkspace;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Shared setup for engine ITs: one Postgres container and one Spring context for all subclasses, a frozen clock,
 * no background poller, no backoff jitter. {@link #settle} drives a run deterministically: it waits (Awaitility)
 * until no attempt is in flight, then jumps the clock to the next backoff expiry and ticks. No sleeps.
 */
@SpringBootTest(properties = {
        "app.scheduler.polling-enabled=false",
        "app.scheduler.backoff-jitter=0",
        "app.clock.fixed-at=2026-01-01T00:00:00Z",
        "app.reports.dir=target/test-runs"})
@AutoConfigureMockMvc
public abstract class EngineITBase {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired protected RunEngine engine;
    @Autowired protected RunQueries queries;
    @Autowired protected ApprovalService approvals;
    @Autowired protected FakeAgentScripts scripts;
    @Autowired protected FakeWorkspace workspace;
    @Autowired protected AppClock clock;
    @Autowired protected StageScheduler scheduler;
    @Autowired protected AuditLog audit;
    @Autowired protected ArtifactService artifacts;
    @Autowired protected DecisionService decisions;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected MockMvc mvc;

    @BeforeEach
    void cleanSlate() {
        scripts.reset();
        workspace.reset();
    }

    @AfterEach
    void stopLeftovers() {
        scripts.reset();
        for (var run : queries.list()) {
            if (!run.state().terminal()) {
                try {
                    engine.stop(run.id(), "human:test-cleanup", "test finished");
                } catch (RuntimeException ignored) {
                    // already stopping
                }
            }
        }
        awaitIdle();
        if (engine.killSwitchEngaged()) {
            engine.setKillSwitch(false, "human:test-cleanup");
        }
    }

    protected UUID start(String requirement) {
        return engine.createRun(requirement, "human:tester", null);
    }

    protected void awaitIdle() {
        await().atMost(Duration.ofSeconds(30)).until(scheduler::isIdle);
    }

    /** Drives the run until it is terminal or waiting for a human. */
    protected RunView settle(UUID runId) {
        for (int i = 0; i < 200; i++) {
            awaitIdle();
            RunView run = queries.view(runId);
            boolean busy = current(run).stream().anyMatch(s -> s.state() == StageState.RUNNING);
            if (!busy && (run.state().terminal() || run.state().awaitingHuman())) {
                return run;
            }
            current(run).stream()
                    .filter(s -> s.state() == StageState.READY && s.notBefore() != null)
                    .map(StageView::notBefore)
                    .filter(Objects::nonNull)
                    .min(Comparator.naturalOrder())
                    .ifPresent(clock::set);
            engine.tick(runId);
        }
        return fail("run %s did not settle: %s", runId, queries.view(runId).state());
    }

    protected RunView settleTo(UUID runId, RunState expected) {
        RunView run = settle(runId);
        if (run.state() != expected) {
            fail("expected %s but run is %s (%s); stages: %s", expected, run.state(), run.stateReason(),
                    current(run).stream().map(s -> s.stageId() + "=" + s.state()).toList());
        }
        return run;
    }

    /** Latest generation of every stage. */
    protected static List<StageView> current(RunView run) {
        return run.stages().stream()
                .filter(s -> run.stages().stream().noneMatch(o -> o.stageId().equals(s.stageId()) && o.generation() > s.generation()))
                .toList();
    }

    protected static StageView stage(RunView run, String stageId) {
        return current(run).stream().filter(s -> s.stageId().equals(stageId)).findFirst().orElseThrow();
    }

    protected static List<StageView> generations(RunView run, String stageId) {
        return run.stages().stream().filter(s -> s.stageId().equals(stageId)).toList();
    }

    protected void approve(UUID runId, String stageId) {
        approvals.approve(runId, stageId, "human:alice", "looks good", null, null);
    }

    protected Instant now() {
        return clock.instant();
    }
}
