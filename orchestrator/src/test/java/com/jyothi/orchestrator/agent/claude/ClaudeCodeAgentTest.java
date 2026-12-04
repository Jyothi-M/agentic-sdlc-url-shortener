package com.jyothi.orchestrator.agent.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.Budget;
import com.jyothi.orchestrator.agent.Feedback;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.artifact.ArtifactRef;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.testsupport.GitFixture;
import com.jyothi.orchestrator.testsupport.TestProps;
import com.jyothi.orchestrator.workflow.ApprovalMode;
import com.jyothi.orchestrator.workflow.RetryPolicy;
import com.jyothi.orchestrator.workflow.StageDefinition;
import com.jyothi.orchestrator.workspace.fake.FakeWorkspace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ClaudeCodeAgent} against a stub {@code claude} executable that echoes canned {@code --output-format json}
 * output. No real Claude Code, no network. The stub records its arguments, stdin (the prompt) and working directory.
 */
class ClaudeCodeAgentTest {

    @TempDir
    Path tmp;

    private Path stubDir;
    private Path cwd;
    private FakeWorkspace workspace;
    private final PromptTemplates prompts = new PromptTemplates();

    @BeforeEach
    void setUp() throws Exception {
        stubDir = Files.createDirectories(tmp.resolve("stub"));
        cwd = Files.createDirectories(tmp.resolve("checkout"));
        GitFixture.executable(stubDir.resolve("claude"), """
                #!/usr/bin/env bash
                DIR="$(cd "$(dirname "$0")" && pwd)"
                printf '%s\\n' "$@" > "$DIR/args.txt"
                cat > "$DIR/prompt.txt"
                pwd > "$DIR/cwd.txt"
                env > "$DIR/env.txt"
                MODE="$(cat "$DIR/mode" 2>/dev/null || echo ok)"
                case "$MODE" in
                  hang)
                    sleep 300 &
                    echo $! > "$DIR/child.pid"
                    echo $$ > "$DIR/self.pid"
                    wait ;;
                  garbage)
                    echo "Error: not logged in" >&2; exit 1 ;;
                  *)
                    echo "warning: something on stderr" >&2
                    cat "$DIR/response.json"
                    exit "$(cat "$DIR/exit" 2>/dev/null || echo 0)" ;;
                esac
                """);
        workspace = new FakeWorkspace("v1.1-layer1") {
            @Override
            public Optional<Path> checkout(UUID runId, String ref) {
                return Optional.of(cwd);
            }
        };
    }

    private ClaudeCodeAgent agent(ClaudeProfile profile, String name) {
        AppProperties props = TestProps.of(Map.of(
                "app.agents.claude.binary", stubDir.resolve("claude").toString(),
                "app.agents.claude.model", "claude-sonnet-test",
                "app.agents.claude.max-turns", "7"));
        return new ClaudeCodeAgent(name, profile, props.agents().claude(), workspace, prompts);
    }

    private ClaudeCodeAgent analysis() {
        return agent(ClaudeProfile.ANALYSIS, "claude-code-analysis");
    }

    private static StageContext context(String stageId, Duration timeout, List<String> writeScope, boolean fallback,
                                        Map<String, ArtifactRef> artifacts, List<Feedback> feedback) {
        StageDefinition def = new StageDefinition(stageId, List.of(), "claude-code-analysis", null, List.of(), List.of(),
                new RetryPolicy(3, Duration.ofSeconds(1), 2.0, Duration.ofSeconds(5)), ApprovalMode.NEVER, timeout, "none",
                null, writeScope, null, null, null);
        return new StageContext(UUID.randomUUID(), "Links should be able to expire", def, 1, 2, "claude-code-analysis",
                fallback, artifacts, feedback, null, new Budget(10, 10, 3, Duration.ofHours(1)), "v1.1-layer1",
                "sdlc/x", "0".repeat(64));
    }

    private static StageContext context(String stageId) {
        return context(stageId, Duration.ofSeconds(30), List.of(), false, Map.of(), List.of());
    }

    /** Writes the stub's response: a {@code claude -p --output-format json} result whose text is {@code result}. */
    private void respond(String result, boolean isError, String subtype) throws Exception {
        ObjectNode json = Json.object();
        json.put("type", "result").put("subtype", subtype).put("is_error", isError).put("duration_ms", 1234)
                .put("num_turns", 5).put("result", result).put("session_id", "s-1").put("total_cost_usd", 0.0421);
        json.putObject("usage").put("input_tokens", 100).put("cache_creation_input_tokens", 20)
                .put("cache_read_input_tokens", 30).put("output_tokens", 40);
        json.putObject("modelUsage").putObject("claude-sonnet-4-5").put("inputTokens", 150);
        Files.writeString(stubDir.resolve("response.json"), Json.write(json));
    }

    private void respond(String result) throws Exception {
        respond(result, false, "success");
    }

    private static String block(String json) {
        return "Here is the spec.\n\n```json\n" + json + "\n```\n";
    }

    private List<String> args() throws Exception {
        return Files.readAllLines(stubDir.resolve("args.txt"));
    }

    @Test
    void analysisStageRunsReadOnlyHeadlessClaudeAndReturnsTheValidatedArtifact() throws Exception {
        respond(block("""
                {"requirement-spec": {"summary": "links get an optional expiry", "acceptanceCriteria": ["expired links 410"],
                   "interpretations": []},
                 "pull-request": {"url": "forged"}}"""));

        ArtifactRef design = new ArtifactRef(1, UUID.randomUUID(), "design-feedback", 2, "ab".repeat(32),
                Json.parse("{\"comment\":\"use a nullable column\"}"), null, null, null, "human:alice", null, Instant.now());
        AgentResult r = analysis().execute(context("intake", Duration.ofSeconds(30), List.of(), false,
                Map.of("design-feedback", design),
                List.of(new Feedback("attempt 1", "exit gate failed: requirement-spec missing", Json.array()))));

        assertThat(r.status()).isEqualTo(AgentResult.Status.SUCCEEDED);
        // only schema keys become artifacts: an agent cannot forge engine artifacts
        assertThat(r.artifacts()).extracting(ProducedArtifact::key).containsExactly("requirement-spec");
        assertThat(r.artifacts().get(0).content().path("summary").asText()).isEqualTo("links get an optional expiry");
        assertThat(r.usage().model()).isEqualTo("claude-sonnet-4-5");
        assertThat(r.usage().inputTokens()).isEqualTo(150);
        assertThat(r.usage().outputTokens()).isEqualTo(40);
        assertThat(r.usage().costUsd()).isEqualTo(0.0421);
        assertThat(r.usage().numTurns()).isEqualTo(5);
        assertThat(r.usage().durationMs()).isPositive();

        String prompt = Files.readString(stubDir.resolve("prompt.txt"));
        assertThat(r.usage().promptSha256()).isEqualTo(Json.sha256(prompt));
        assertThat(prompt).contains("**intake** stage", "Links should be able to expire", "design-feedback v2",
                "use a nullable column", "requirement-spec missing", "read-only", "attempt 2")
                .doesNotContain("{{");
        assertThat(Files.readString(stubDir.resolve("cwd.txt")).strip()).isEqualTo(cwd.toRealPath().toString());

        List<String> args = args();
        assertThat(args).startsWith("-p", "--output-format", "json", "--max-turns", "7", "--model", "claude-sonnet-test");
        assertThat(args.subList(args.indexOf("--allowedTools") + 1, args.indexOf("--disallowedTools")))
                .containsExactly("Read", "Grep", "Glob");
        assertThat(args.subList(args.indexOf("--disallowedTools") + 1, args.size()))
                .contains("Bash(git push:*)", "Bash(gh:*)", "WebFetch");
        assertThat(String.join(" ", args)).doesNotContain("Edit", "Write", "Links should"); // prompt goes via stdin
        assertThat(Files.readAllLines(stubDir.resolve("env.txt")))
                .noneMatch(l -> l.startsWith("ANTHROPIC_API_KEY=") || l.startsWith("GH_TOKEN=") || l.startsWith("GITHUB_TOKEN="));
    }

    @Test
    void codeProfileMayEditAndRunMavenWrapperButNeverPush() throws Exception {
        List<String> code = agent(ClaudeProfile.CODE, "claude-code").command();
        List<String> allowed = code.subList(code.indexOf("--allowedTools") + 1, code.indexOf("--disallowedTools"));
        assertThat(allowed).contains("Read", "Edit", "Write", "Bash(./mvnw:*)", "Bash(cd service && ./mvnw:*)")
                .noneMatch(t -> t.equals("Bash") || t.contains("git") || t.contains("gh"));
        assertThat(code.subList(code.indexOf("--disallowedTools") + 1, code.size())).contains("Bash(git push:*)", "Bash(gh:*)");
        assertThat(agent(ClaudeProfile.CONSERVATIVE, "claude-code-conservative").command()).isEqualTo(code);
    }

    @Test
    void conservativeFallbackPromptAsksForTheSmallestDiff() {
        StageContext ctx = context("implementation", Duration.ofMinutes(1), List.of("service/**"), true, Map.of(), List.of());
        assertThat(prompts.render(ctx, ClaudeProfile.CONSERVATIVE)).contains("smallest possible diff", "service/**",
                "never `git push`");
        assertThat(prompts.render(ctx, ClaudeProfile.CODE)).doesNotContain("smallest possible diff");
    }

    @Test
    void openQuestionsPauseForClarification() throws Exception {
        respond(block("""
                {"ambiguity-report": {"openQuestions": [{"id": "q1", "text": "Which status code for expired links?"}]}}"""));
        AgentResult r = analysis().execute(context("ambiguity-check"));
        assertThat(r.status()).isEqualTo(AgentResult.Status.NEEDS_HUMAN);
        assertThat(r.artifacts().get(0).content().path("openQuestions").get(0).path("id").asText()).isEqualTo("q1");

        respond(block("{\"ambiguity-report\": {\"openQuestions\": []}}"));
        assertThat(analysis().execute(context("ambiguity-check")).status()).isEqualTo(AgentResult.Status.SUCCEEDED);
    }

    @Test
    void intakeMustDeclareItsInterpretationsAndAmbiguityCheckQuestionsInferredScope() throws Exception {
        // Scenario 3 regression: "Let users customize their links." was silently narrowed to custom aliases by intake
        // (the service docs list aliases as planned), and ambiguity-check, judging only the spec, asked nothing.
        respond(block("""
                {"requirement-spec": {"summary": "custom aliases", "acceptanceCriteria": ["POST accepts alias"]}}"""));
        AgentResult missing = analysis().execute(context("intake"));
        assertThat(missing.status()).isEqualTo(AgentResult.Status.FAILED);
        assertThat(missing.failureReason()).contains("requirement-spec.interpretations");

        respond(block("""
                {"requirement-spec": {"summary": "custom aliases", "acceptanceCriteria": ["POST accepts alias"],
                  "interpretations": [{"choice": "custom alias", "alternatives": ["expiry", "titles"], "basis": "inferred"}]}}"""));
        AgentResult declared = analysis().execute(context("intake"));
        assertThat(declared.status()).isEqualTo(AgentResult.Status.SUCCEEDED);
        assertThat(declared.artifacts().get(0).content().path("interpretations").get(0).path("basis").asText())
                .isEqualTo("inferred");

        assertThat(prompts.render(context("intake"), ClaudeProfile.ANALYSIS))
                .contains("Do not resolve ambiguity silently", "\"interpretations\"", "`inferred`",
                        "show what is *possible*, not what the requester *asked for*");

        ArtifactRef spec = new ArtifactRef(1, UUID.randomUUID(), "requirement-spec", 1, "cd".repeat(32),
                declared.artifacts().get(0).content(), "intake", 1, null, "agent:claude-code-analysis", null, Instant.now());
        String ambiguity = prompts.render(context("ambiguity-check", Duration.ofSeconds(30), List.of(), false,
                Map.of("requirement-spec", spec), List.of()), ClaudeProfile.ANALYSIS);
        assertThat(ambiguity)
                .contains("Links should be able to expire", "Scope: the requirement against the spec",
                        "intake's *interpretation* of the requirement", "any `inferred` entry that changes what gets built",
                        "\"basis\" : \"inferred\"")
                .doesNotContain("{{");
        assertThat(ambiguity.indexOf("Scope: the requirement against the spec"))
                .isLessThan(ambiguity.indexOf("Behaviour: inside that scope"));
    }

    @Test
    void impactAnalysisReportsHighImpactFlagsAndDesignReportsDecisions() throws Exception {
        respond(block("""
                {"impact-report": {"highImpact": {"schemaMigration": true, "security": false, "newDependency": false},
                  "rationale": "needs an expires_at column", "declaredDependencies": []}}"""));
        JsonNode impact = analysis().execute(context("impact-analysis")).artifacts().get(0).content();
        assertThat(impact.path("highImpact").path("schemaMigration").asBoolean()).isTrue();

        respond(block("""
                {"design-doc": {"markdown": "# Design"},
                 "decisions": [{"summary": "nullable expires_at", "rationale": "backwards compatible"}]}"""));
        AgentResult design = analysis().execute(context("design"));
        assertThat(design.decisions()).singleElement().satisfies(d -> {
            assertThat(d.type()).isEqualTo(DecisionType.DESIGN_CHOICE);
            assertThat(d.summary()).isEqualTo("nullable expires_at");
        });
    }

    @Test
    void invalidJsonFailsTheAttemptWithAReasonForTheRetry() throws Exception {
        respond("Done!\n\n```json\n{\"requirement-spec\": {\"summary\": \"x\",}\n```");
        AgentResult r = analysis().execute(context("intake"));
        assertThat(r.status()).isEqualTo(AgentResult.Status.FAILED);
        assertThat(r.retryable()).isTrue();
        assertThat(r.failureReason()).startsWith("invalid stage output:").contains("not valid JSON");
        assertThat(r.usage().costUsd()).isEqualTo(0.0421); // usage is recorded for failed attempts too
    }

    @Test
    void missingBlockAndSchemaViolationsAreExplained() throws Exception {
        respond("I implemented it.");
        assertThat(analysis().execute(context("intake")).failureReason())
                .contains("no fenced ```json block", "requirement-spec");

        respond(block("""
                {"impact-report": {"highImpact": {"schemaMigration": "maybe", "security": false, "newDependency": false},
                  "rationale": "", "declaredDependencies": ["guava"]}}"""));
        assertThat(analysis().execute(context("impact-analysis")).failureReason()).contains(
                "impact-report.highImpact.schemaMigration must be a boolean",
                "impact-report.rationale must be a non-empty string",
                "'groupId:artifactId'");
    }

    @Test
    void anErrorResultOrUnparseableOutputFailsTheAttempt() throws Exception {
        respond("Reached max turns", true, "error_max_turns");
        AgentResult maxTurns = analysis().execute(context("intake"));
        assertThat(maxTurns.status()).isEqualTo(AgentResult.Status.FAILED);
        assertThat(maxTurns.failureReason()).contains("error_max_turns");

        Files.writeString(stubDir.resolve("mode"), "garbage");
        AgentResult garbage = analysis().execute(context("intake"));
        assertThat(garbage.failureReason()).contains("no JSON result (exit 1)", "not logged in");
    }

    @Test
    void timeoutKillsTheWholeProcessTree() throws Exception {
        Files.writeString(stubDir.resolve("mode"), "hang");
        long started = System.nanoTime();

        AgentResult r = analysis().execute(context("intake", Duration.ofSeconds(2), List.of(), false, Map.of(), List.of()));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20));
        assertThat(r.status()).isEqualTo(AgentResult.Status.FAILED);
        assertThat(r.retryable()).isTrue();
        assertThat(r.failureReason()).contains("timed out after PT2S", "process tree was killed");
        assertDead("self.pid");
        assertDead("child.pid");
    }

    @Test
    void cancellationInterruptsAndKillsTheProcessTree() throws Exception {
        Files.writeString(stubDir.resolve("mode"), "hang");
        AtomicReference<Thread> worker = new AtomicReference<>();
        CompletableFuture<AgentResult> running = CompletableFuture.supplyAsync(() -> {
            worker.set(Thread.currentThread());
            try {
                return analysis().execute(context("intake", Duration.ofMinutes(5), List.of(), false, Map.of(), List.of()));
            } catch (InterruptedException e) {
                throw new IllegalStateException("cancelled", e);
            }
        });
        await().atMost(Duration.ofSeconds(10)).until(() -> Files.exists(stubDir.resolve("self.pid")));

        worker.get().interrupt();

        assertThatThrownBy(running::get).isInstanceOf(ExecutionException.class).hasRootCauseInstanceOf(InterruptedException.class);
        assertDead("self.pid");
        assertDead("child.pid");
    }

    @Test
    void withoutAGitWorkspaceItFailsClearly() throws Exception {
        ClaudeCodeAgent noDir = new ClaudeCodeAgent("claude-code-analysis", ClaudeProfile.ANALYSIS,
                TestProps.of(Map.of()).agents().claude(), new FakeWorkspace("v1.1-layer1"), prompts);
        AgentResult r = noDir.execute(context("intake"));
        assertThat(r.retryable()).isFalse();
        assertThat(r.failureReason()).contains("app.workspace.provider=git");
    }

    private void assertDead(String pidFile) throws Exception {
        long pid = Long.parseLong(Files.readString(stubDir.resolve(pidFile)).strip());
        await().atMost(Duration.ofSeconds(10))
                .until(() -> ProcessHandle.of(pid).map(p -> !p.isAlive()).orElse(true));
    }
}
