package com.jyothi.orchestrator.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.approval.ApprovalService;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.ArtifactService;
import com.jyothi.orchestrator.audit.AuditEvent;
import com.jyothi.orchestrator.audit.AuditLog;
import com.jyothi.orchestrator.common.AppClock;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.run.RunEngine;
import com.jyothi.orchestrator.run.RunQueries;
import com.jyothi.orchestrator.run.RunState;
import com.jyothi.orchestrator.run.RunViews.RunView;
import com.jyothi.orchestrator.run.RunViews.StageView;
import com.jyothi.orchestrator.run.StageScheduler;
import com.jyothi.orchestrator.run.StageState;
import com.jyothi.orchestrator.testsupport.GitFixture;
import com.jyothi.orchestrator.workspace.Workspace;
import com.jyothi.orchestrator.workspace.git.GitWorkspace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The real implementations end to end: {@code app.agents.provider=claude-code} and {@code app.workspace.provider=git},
 * with a stub {@code claude} (canned JSON per stage, writes files in its working directory), the fixture's stub
 * {@code service/mvnw} and stub {@code gh}, and a local bare remote. No real Claude Code, no network, no GitHub.
 */
@SpringBootTest(properties = {
        "app.agents.provider=claude-code",
        "app.workspace.provider=git",
        "app.scheduler.polling-enabled=false",
        "app.scheduler.backoff-jitter=0",
        "app.clock.fixed-at=2026-01-01T00:00:00Z",
        "app.reports.dir=target/test-runs-real"})
class RealAgentsEndToEndIT {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static final GitFixture FX;
    static final Path CLAUDE_DIR;

    static {
        POSTGRES.start();
        try {
            Path dir = Files.createTempDirectory("sdlc-e2e-");
            FX = GitFixture.create(dir.resolve("fixture"));
            CLAUDE_DIR = Files.createDirectories(dir.resolve("claude"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        writeClaudeStub();
    }

    @DynamicPropertySource
    static void target(DynamicPropertyRegistry registry) {
        registry.add("app.target.repo-path", FX.repo::toString);
        registry.add("app.target.worktree-root", FX.worktrees::toString);
        registry.add("app.agents.claude.binary", () -> CLAUDE_DIR.resolve("claude").toString());
        registry.add("app.agents.claude.model", () -> "claude-test");
        registry.add("app.workspace.github.binary", FX.gh::toString);
    }

    @Autowired RunEngine engine;
    @Autowired RunQueries queries;
    @Autowired ApprovalService approvals;
    @Autowired ArtifactService artifacts;
    @Autowired AuditLog audit;
    @Autowired AppClock clock;
    @Autowired StageScheduler scheduler;
    @Autowired Workspace workspace;

    @BeforeEach
    void cleanLog() throws IOException {
        Files.deleteIfExists(CLAUDE_DIR.resolve("calls.log"));
    }

    @Test
    void requirementToDraftPrWithRealGitWorkspaceAndStubClaude() throws Exception {
        assertThat(workspace).isInstanceOf(GitWorkspace.class);
        UUID id = engine.createRun("Links should be able to expire", "human:tester", null);

        RunView waiting = settle(id);
        assertThat(waiting.state()).as("%s: %s", waiting.stateReason(), stages(waiting)).isEqualTo(RunState.AWAITING_APPROVAL);
        assertThat(waiting.pendingCheckpoint().stageId()).isEqualTo("final-approval");
        assertThat(stage(waiting, "design-approval").state()).isEqualTo(StageState.SKIPPED);

        // every model stage ran headless Claude Code, with its profile's tools and its own working directory
        List<String> calls = Files.readAllLines(CLAUDE_DIR.resolve("calls.log"));
        assertThat(calls).extracting(c -> c.split(" ")[0]).containsSubsequence("intake", "ambiguity-check",
                "impact-analysis", "design", "implementation", "release-readiness").contains("tests", "docs");
        assertThat(calls).filteredOn(c -> c.startsWith("implementation ")).singleElement().asString()
                .contains("/implementation-g1-a1", "Edit");
        assertThat(calls).filteredOn(c -> c.startsWith("design ")).singleElement().asString()
                .contains("/read-").doesNotContain("Edit");

        // the draft PR: pushed by the orchestrator to the run branch, only service/** changed, main untouched
        ArtifactRef pr = artifacts.latest(id, "pull-request").orElseThrow();
        assertThat(pr.content().path("draft").asBoolean()).isTrue();
        assertThat(pr.content().path("url").asText()).isEqualTo("https://github.example/o/r/pull/7");
        String branch = waiting.branch();
        assertThat(FX.remoteBranches()).contains(branch);
        String pushed = FX.remoteSha(branch);
        assertThat(pushed).isEqualTo(artifacts.latest(id, "merge-result").orElseThrow().content().path("commit").asText());
        assertThat(workspace.diff(GitFixture.BASE_TAG, pushed).changes()).extracting(c -> c.path()).containsExactly(
                "service/docs/expiry.md",
                "service/src/main/java/com/jyothi/shortener/LinkExpiry.java",
                "service/src/test/java/com/jyothi/shortener/LinkExpiryTest.java");
        assertThat(FX.remoteSha("main")).isEqualTo(FX.sha(GitFixture.BASE_TAG));
        assertThat(FX.ghCalls()).filteredOn(c -> c.startsWith("pr create") && c.contains(branch)).singleElement().asString()
                .contains("--draft", "--base main", "--head " + branch, "--title sdlc: Links should be able to expire");
        assertThat(FX.prBody()).contains("## Release checklist", "- [x] acceptance criteria covered by tests",
                "**Risk:** low", "## Lineage", "design-doc v1", "/api/v1/runs/" + id + "/report", "Merging stays human");

        // usage from the JSON output is recorded per attempt and in the audit trail
        StageView design = stage(waiting, "design");
        assertThat(design.attempts().get(0).costUsd()).isEqualTo(0.01);
        assertThat(design.attempts().get(0).model()).isEqualTo("claude-test");
        assertThat(design.attempts().get(0).numTurns()).isEqualTo(3);
        assertThat(audit.events(id)).filteredOn(e -> e.type().equals("AGENT_CALL")).isNotEmpty()
                .allSatisfy(e -> assertThat(payload(e).path("costUsd").asDouble()).isEqualTo(0.01));

        // final approval marks the PR ready for review; merging stays human
        approvals.approve(id, "final-approval", "human:alice", "ship it", null, null);
        RunView done = settle(id);
        assertThat(done.state()).isEqualTo(RunState.SUCCEEDED);
        await().atMost(Duration.ofSeconds(10)).until(() -> FX.ghCalls().contains("pr ready 7"));
        assertThat(FX.ghCalls()).noneMatch(c -> c.contains("merge"));
        assertThat(audit.verify(id).valid()).isTrue();
    }

    @Test
    void rejectWithAbortClosesThePrAndDeletesTheBranch() {
        UUID id = engine.createRun("Track click counts", "human:tester", null);
        RunView waiting = settle(id);
        assertThat(waiting.state()).isEqualTo(RunState.AWAITING_APPROVAL);
        assertThat(FX.remoteBranches()).contains(waiting.branch());

        approvals.reject(id, "final-approval", "human:alice", "not needed", ApprovalService.RejectMode.ABORT);
        RunView aborted = settle(id);

        assertThat(aborted.state()).isEqualTo(RunState.ROLLED_BACK);
        assertThat(aborted.cleanupRequired()).isFalse();
        assertThat(FX.ghCalls()).anyMatch(c -> c.startsWith("pr close 7"));
        assertThat(FX.remoteBranches()).doesNotContain(waiting.branch());
        assertThat(GitFixture.run(FX.repo, "git", "branch", "--list", waiting.branch())).isBlank();
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private RunView settle(UUID runId) {
        for (int i = 0; i < 200; i++) {
            await().atMost(Duration.ofSeconds(60)).until(scheduler::isIdle);
            RunView run = queries.view(runId);
            boolean busy = current(run).stream().anyMatch(s -> s.state() == StageState.RUNNING);
            if (!busy && (run.state().terminal() || run.state().awaitingHuman())) {
                return run;
            }
            current(run).stream().filter(s -> s.state() == StageState.READY).map(StageView::notBefore)
                    .filter(Objects::nonNull).min(Comparator.naturalOrder()).ifPresent(clock::set);
            engine.tick(runId);
        }
        return fail("run %s did not settle", runId);
    }

    private static List<StageView> current(RunView run) {
        return run.stages().stream().filter(s -> run.stages().stream()
                .noneMatch(o -> o.stageId().equals(s.stageId()) && o.generation() > s.generation())).toList();
    }

    private static StageView stage(RunView run, String stageId) {
        return current(run).stream().filter(s -> s.stageId().equals(stageId)).findFirst().orElseThrow();
    }

    private static List<String> stages(RunView run) {
        return current(run).stream().map(s -> s.stageId() + "=" + s.state()
                + s.attempts().stream().map(a -> " [" + a.failureReason() + "]").toList()).toList();
    }

    private static com.fasterxml.jackson.databind.JsonNode payload(AuditEvent e) {
        return e.payload();
    }

    // ------------------------------------------------------------------------------------------------ stub claude

    /**
     * {@code claude}: finds the stage in the prompt (stdin), logs {@code <stage> <cwd> <args>}, copies
     * {@code files/<stage>/} into its working directory (as an editing agent would), and prints {@code <stage>.json}.
     */
    private static void writeClaudeStub() {
        GitFixture.executable(CLAUDE_DIR.resolve("claude"), """
                #!/usr/bin/env bash
                DIR="$(cd "$(dirname "$0")" && pwd)"
                PROMPT="$(cat)"
                STAGE="$(printf '%s' "$PROMPT" | sed -n 's/^You are the \\*\\*\\([a-z-]*\\)\\*\\* stage.*/\\1/p' | head -1)"
                echo "$STAGE $(pwd) $*" >> "$DIR/calls.log"
                if [ -d "$DIR/files/$STAGE" ]; then cp -R "$DIR/files/$STAGE/." .; fi
                cat "$DIR/$STAGE.json"
                """);
        respond("intake", """
                {"requirement-spec": {"summary": "Links can expire", "acceptanceCriteria": ["expired links return 410"],
                  "interpretations": []}}""");
        respond("ambiguity-check", "{\"ambiguity-report\": {\"openQuestions\": []}}");
        respond("impact-analysis", """
                {"impact-report": {"highImpact": {"schemaMigration": false, "security": false, "newDependency": false},
                  "rationale": "additive, in-memory only", "declaredDependencies": []}}""");
        respond("design", """
                {"design-doc": {"markdown": "# Design: link expiry"},
                 "decisions": [{"summary": "expiry checked on redirect", "rationale": "single place"}]}""");
        respond("implementation", "{\"implementation-report\": {\"summary\": \"added LinkExpiry\"}}");
        respond("tests", "{\"tests-report\": {\"summary\": \"added LinkExpiryTest\"}}");
        respond("docs", "{\"docs-report\": {\"summary\": \"documented expiry\"}}");
        respond("release-readiness", """
                {"release-checklist": {"items": [{"text": "acceptance criteria covered by tests", "done": true}]},
                 "risk-summary": {"risk": "low", "summary": "small additive change"}}""");
        file("implementation", "service/src/main/java/com/jyothi/shortener/LinkExpiry.java",
                "package com.jyothi.shortener;\n\nclass LinkExpiry {\n}\n");
        file("tests", "service/src/test/java/com/jyothi/shortener/LinkExpiryTest.java",
                "package com.jyothi.shortener;\n\nclass LinkExpiryTest {\n}\n");
        file("docs", "service/docs/expiry.md", "# Link expiry\n\nLinks can expire.\n");
    }

    private static void respond(String stage, String block) {
        ObjectNode json = Json.object();
        json.put("type", "result").put("subtype", "success").put("is_error", false).put("num_turns", 3)
                .put("total_cost_usd", 0.01).put("result", "Done.\n\n```json\n" + block + "\n```");
        json.putObject("usage").put("input_tokens", 10).put("output_tokens", 5);
        GitFixture.write(CLAUDE_DIR.resolve(stage + ".json"), Json.write(json) + "\n");
    }

    private static void file(String stage, String path, String content) {
        GitFixture.write(CLAUDE_DIR.resolve("files").resolve(stage).resolve(path), content);
    }
}
