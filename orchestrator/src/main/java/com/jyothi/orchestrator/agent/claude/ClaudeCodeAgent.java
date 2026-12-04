package com.jyothi.orchestrator.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.jyothi.orchestrator.agent.Agent;
import com.jyothi.orchestrator.agent.AgentResult;
import com.jyothi.orchestrator.agent.ProducedArtifact;
import com.jyothi.orchestrator.agent.ProducedDecision;
import com.jyothi.orchestrator.agent.StageContext;
import com.jyothi.orchestrator.agent.Usage;
import com.jyothi.orchestrator.artifact.DecisionType;
import com.jyothi.orchestrator.common.AppProperties;
import com.jyothi.orchestrator.common.Json;
import com.jyothi.orchestrator.common.Processes;
import com.jyothi.orchestrator.workspace.Workspace;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * A model stage run by headless Claude Code: {@code claude -p --output-format json}, with the prompt on stdin, the
 * stage's worktree (writing stages) or a read-only checkout (analysis stages) as working directory, and the
 * profile's tool restrictions. No Claude API and no API key: the CLI uses its own login, and
 * {@code ANTHROPIC_API_KEY} and GitHub tokens are removed from the child's environment.
 *
 * <p>The final message must end with a fenced JSON block matching the stage's schema ({@link StageOutputs});
 * otherwise the attempt fails with the reasons, which the next attempt receives as feedback. The attempt timeout
 * (and cancellation by stop or re-plan) kills the whole process tree. The orchestrator, never the agent,
 * commits and pushes.
 */
public class ClaudeCodeAgent implements Agent {

    /** Removed from the agent's environment: no API key (the CLI's login is used), no GitHub credentials. */
    static final List<String> SCRUBBED_ENV = List.of("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN", "GH_TOKEN",
            "GITHUB_TOKEN", "GH_ENTERPRISE_TOKEN", "GITHUB_ENTERPRISE_TOKEN");

    private static final Duration MIN_TIMEOUT = Duration.ofSeconds(1);

    private final String name;
    private final ClaudeProfile profile;
    private final AppProperties.ClaudeCode config;
    private final Workspace workspace;
    private final PromptTemplates prompts;

    public ClaudeCodeAgent(String name, ClaudeProfile profile, AppProperties.ClaudeCode config, Workspace workspace,
                           PromptTemplates prompts) {
        this.name = name;
        this.profile = profile;
        this.config = config;
        this.workspace = workspace;
        this.prompts = prompts;
    }

    @Override
    public String name() {
        return name;
    }

    public ClaudeProfile profile() {
        return profile;
    }

    @Override
    public AgentResult execute(StageContext ctx) throws InterruptedException {
        String stageId = ctx.stage().id();
        if (!StageOutputs.known(stageId)) {
            return AgentResult.failed("claude-code has no output schema for stage '" + stageId + "'", false);
        }
        Optional<Path> cwd = workingDirectory(ctx);
        if (cwd.isEmpty()) {
            return AgentResult.failed("no working directory for " + stageId + ": headless Claude Code needs "
                    + "app.workspace.provider=git", false);
        }
        String prompt = prompts.render(ctx, profile);
        String promptSha = Json.sha256(prompt);
        Duration timeout = timeout(ctx);
        List<String> command = command();

        Processes.Result run;
        try {
            run = Processes.run(command, cwd.get(), env -> SCRUBBED_ENV.forEach(env::remove), prompt, timeout);
        } catch (Processes.StartException e) {
            return AgentResult.failed("cannot run Claude Code (" + config.binary() + "): " + e.getMessage(), false);
        }
        long durationMs = run.duration().toMillis();
        if (run.timedOut()) {
            return failed("Claude Code timed out after " + timeout + "; its process tree was killed",
                    new Usage(defaultModel(), 0, 0, promptSha, null, durationMs, 0));
        }

        Optional<JsonNode> result = resultJson(run.output());
        if (result.isEmpty()) {
            return failed("Claude Code produced no JSON result (exit " + run.exitCode() + "): "
                    + abbreviate(run.tail(5)), new Usage(defaultModel(), 0, 0, promptSha, null, durationMs, 0));
        }
        JsonNode json = result.get();
        Usage usage = usage(json, promptSha, durationMs);
        if (run.exitCode() != 0 || json.path("is_error").asBoolean(false)
                || !"success".equals(json.path("subtype").asText("success"))) {
            return failed("Claude Code failed (exit " + run.exitCode() + ", " + json.path("subtype").asText("error")
                    + "): " + abbreviate(json.path("result").asText("")), usage);
        }

        StageOutputs.Outcome outcome = StageOutputs.parse(stageId, json.path("result").asText(""));
        if (!outcome.valid()) {
            return failed("invalid stage output: " + String.join("; ", outcome.problems()), usage);
        }
        if (stageId.equals("implementation") && ctx.workspace() != null && workspace.isClean(ctx.workspace())) {
            return failed("implementation made no changes to the worktree", usage);
        }
        return succeeded(stageId, outcome.parsed(), usage);
    }

    /** The command line; the prompt goes to stdin, so it never shows in a process list. */
    List<String> command() {
        List<String> cmd = new ArrayList<>(List.of(config.binary(), "-p", "--output-format", "json",
                "--max-turns", String.valueOf(config.maxTurns())));
        if (config.model() != null && !config.model().isBlank()) {
            cmd.add("--model");
            cmd.add(config.model());
        }
        AppProperties.Profiles p = config.profiles();
        cmd.add("--allowedTools");
        cmd.addAll(profile.writes() ? p.codeAllowedTools() : p.analysisAllowedTools());
        if (!p.disallowedTools().isEmpty()) {
            cmd.add("--disallowedTools");
            cmd.addAll(p.disallowedTools());
        }
        cmd.addAll(config.extraArgs());
        return cmd;
    }

    private Optional<Path> workingDirectory(StageContext ctx) {
        if (ctx.workspace() != null) {
            return workspace.directory(ctx.workspace());
        }
        // analysis stages read the most recent code the run has: the merged commit, else the implementation, else base
        String ref = ctx.artifact("merge-result").map(m -> m.content().path("commit").asText(null))
                .or(() -> ctx.artifact("implementation-change-set").map(c -> c.content().path("commit").asText(null)))
                .orElse(ctx.baseRef());
        return workspace.checkout(ctx.runId(), ref);
    }

    private static Duration timeout(StageContext ctx) {
        Duration timeout = ctx.stage().timeout();
        Duration left = ctx.budget() == null ? null : ctx.budget().wallTimeLeft();
        if (left != null && left.compareTo(timeout) < 0) {
            timeout = left;
        }
        return timeout.compareTo(MIN_TIMEOUT) < 0 ? MIN_TIMEOUT : timeout;
    }

    private AgentResult succeeded(String stageId, StageOutputs.Parsed parsed, Usage usage) {
        List<ProducedArtifact> artifacts = new ArrayList<>();
        parsed.artifacts().forEach((key, content) -> artifacts.add(new ProducedArtifact(key, content)));
        DecisionType type = stageId.equals("design") ? DecisionType.DESIGN_CHOICE : DecisionType.STAGE_OUTPUT;
        List<ProducedDecision> decisions = parsed.decisions().stream()
                .map(d -> new ProducedDecision(type, d.path("summary").asText(), d.path("rationale").asText(null)))
                .toList();
        JsonNode questions = parsed.artifacts().getOrDefault("ambiguity-report", Json.object()).path("openQuestions");
        AgentResult.Status status = questions.isArray() && !questions.isEmpty()
                ? AgentResult.Status.NEEDS_HUMAN : AgentResult.Status.SUCCEEDED;
        return new AgentResult(status, false, null, artifacts, decisions, false, null, usage);
    }

    private static AgentResult failed(String reason, Usage usage) {
        return new AgentResult(AgentResult.Status.FAILED, true, reason, List.of(), List.of(), false, null, usage);
    }

    private Usage usage(JsonNode json, String promptSha, long durationMs) {
        JsonNode u = json.path("usage");
        long input = u.path("input_tokens").asLong(0) + u.path("cache_creation_input_tokens").asLong(0)
                + u.path("cache_read_input_tokens").asLong(0);
        long output = u.path("output_tokens").asLong(0);
        String model = defaultModel();
        Iterator<String> models = json.path("modelUsage").fieldNames();
        if (models.hasNext()) {
            model = models.next();
        }
        JsonNode cost = json.path("total_cost_usd");
        if (cost.isMissingNode()) {
            cost = json.path("cost_usd");
        }
        return new Usage(model, input, output, promptSha, cost.isNumber() ? cost.asDouble() : null, durationMs,
                json.path("num_turns").asInt(0));
    }

    private String defaultModel() {
        return config.model() == null || config.model().isBlank() ? "claude-code" : config.model();
    }

    /**
     * The {@code --output-format json} result object. stderr is merged into the output, so this takes the whole
     * output if it parses, else the last line that is a JSON object of {@code "type": "result"}.
     */
    static Optional<JsonNode> resultJson(String output) {
        Optional<JsonNode> whole = tryParse(output.strip());
        if (whole.isPresent() && whole.get().isObject()) {
            return whole;
        }
        List<String> lines = output.lines().toList();
        for (int i = lines.size() - 1; i >= 0; i--) {
            String line = lines.get(i).strip();
            if (line.startsWith("{")) {
                Optional<JsonNode> node = tryParse(line);
                if (node.isPresent() && "result".equals(node.get().path("type").asText())) {
                    return node;
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<JsonNode> tryParse(String text) {
        if (text.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(Json.parse(text));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        return flat.length() > 500 ? flat.substring(0, 500) + "…" : flat;
    }

    @Override
    public String toString() {
        return "ClaudeCodeAgent[" + name + ", " + profile + "]";
    }
}
