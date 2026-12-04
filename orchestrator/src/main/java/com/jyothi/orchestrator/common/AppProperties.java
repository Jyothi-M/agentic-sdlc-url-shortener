package com.jyothi.orchestrator.common;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** All {@code app.*} settings. See {@code application.yml} and docs/ARCHITECTURE.md for what each controls. */
@ConfigurationProperties("app")
public record AppProperties(
        @DefaultValue Workflow workflow,
        @DefaultValue Target target,
        @DefaultValue Scheduler scheduler,
        @DefaultValue Budgets budgets,
        @DefaultValue Safety safety,
        @DefaultValue Policy policy,
        @DefaultValue Reports reports,
        @DefaultValue Agents agents,
        @DefaultValue Workspace workspace,
        @DefaultValue ClockSettings clock) {

    public record Workflow(@DefaultValue("classpath:workflows/sdlc.yml") String definition) {}

    public record Target(
            @DefaultValue("..") String repoPath,
            @DefaultValue("v1.1-layer1") String baseRef,
            @DefaultValue("service/**") List<String> allowedPaths,
            @DefaultValue("service") String moduleDir,
            @DefaultValue("/tmp/sdlc-worktrees") String worktreeRoot,
            @DefaultValue("sdlc/") String branchPrefix) {}

    /**
     * @param maxParallelStages bounded executor size, shared by all runs
     * @param pollingEnabled    periodic tick (backoff expiry, timeouts, budgets); tests disable it and tick by hand
     * @param backoffJitter     fraction of the backoff added as random jitter (0 = deterministic)
     */
    public record Scheduler(
            @DefaultValue("4") int maxParallelStages,
            @DefaultValue("true") boolean pollingEnabled,
            @DefaultValue("1000") long pollIntervalMs,
            @DefaultValue("0.2") double backoffJitter) {}

    public record Budgets(
            @DefaultValue("2h") Duration maxWallTime,
            @DefaultValue("60") int maxAgentCalls,
            @DefaultValue("10") int maxRetries,
            @DefaultValue("3") int maxReplans) {}

    public record Safety(@DefaultValue("false") boolean killSwitch) {}

    public record Policy(
            @DefaultValue("1500") int maxDiffLines,
            @DefaultValue("service/src/main/resources/db/migration") String migrationDir,
            @DefaultValue("service/pom.xml") String pomPath) {}

    public record Reports(@DefaultValue("runs") String dir) {}

    /**
     * @param provider {@code fake} (scripted, the default and what tests use) or {@code claude-code} (headless
     *                 {@code claude -p} for every model stage)
     */
    public record Agents(@DefaultValue("fake") String provider, @DefaultValue ClaudeCode claude) {}

    /**
     * Headless Claude Code. No API key: the CLI uses its own login.
     *
     * @param binary    the {@code claude} executable (a name on PATH or an absolute path)
     * @param model     {@code --model}; blank = the CLI's default
     * @param maxTurns  {@code --max-turns} per attempt
     * @param profiles  tool restrictions per profile ({@code analysis}, {@code code}, {@code conservative})
     * @param extraArgs appended to every invocation (e.g. {@code --strict-mcp-config})
     */
    public record ClaudeCode(
            @DefaultValue("claude") String binary,
            @DefaultValue("") String model,
            @DefaultValue("40") int maxTurns,
            @DefaultValue Profiles profiles,
            @DefaultValue({}) List<String> extraArgs) {}

    public record Profiles(
            @DefaultValue({"Read", "Grep", "Glob"}) List<String> analysisAllowedTools,
            @DefaultValue({"Read", "Grep", "Glob", "Edit", "Write", "Bash(./mvnw:*)", "Bash(cd service && ./mvnw:*)"})
            List<String> codeAllowedTools,
            @DefaultValue({"Bash(git push:*)", "Bash(git remote:*)", "Bash(gh:*)", "Bash(curl:*)", "Bash(wget:*)",
                    "WebFetch", "WebSearch"})
            List<String> disallowedTools) {}

    /** @param provider {@code fake} (in-memory, the default and what tests use) or {@code git} (real worktrees, gh) */
    public record Workspace(@DefaultValue("fake") String provider, @DefaultValue Git git, @DefaultValue GitHub github) {}

    /**
     * @param binary         the {@code git} executable
     * @param remote         remote the run branch is pushed to
     * @param authorName     author and committer of the orchestrator's commits
     * @param gitTimeout     per git command
     * @param compileTimeout {@code ./mvnw -B -q compile} for the {@code builtin:compiles} gate
     * @param verifyTimeout  {@code ./mvnw -B verify} for {@code builtin:mvn-verify}
     * @param verifyArgs     arguments after {@code ./mvnw}
     */
    public record Git(
            @DefaultValue("git") String binary,
            @DefaultValue("origin") String remote,
            @DefaultValue("sdlc-orchestrator") String authorName,
            @DefaultValue("sdlc-orchestrator@localhost") String authorEmail,
            @DefaultValue("2m") Duration gitTimeout,
            @DefaultValue("10m") Duration compileTimeout,
            @DefaultValue("20m") Duration verifyTimeout,
            @DefaultValue({"-B", "-q", "compile"}) List<String> compileArgs,
            @DefaultValue({"-B", "verify"}) List<String> verifyArgs) {}

    /**
     * @param binary     the {@code gh} executable (authenticated via {@code gh auth login} or {@code GH_TOKEN})
     * @param baseBranch the branch draft PRs target
     * @param runReportUrl link to the run report in the PR body; {@code {runId}} is replaced
     */
    public record GitHub(
            @DefaultValue("gh") String binary,
            @DefaultValue("main") String baseBranch,
            @DefaultValue("2m") Duration timeout,
            @DefaultValue("http://localhost:8081/api/v1/runs/{runId}/report") String runReportUrl) {}

    /** @param fixedAt when set, time stands still at this instant and only moves via {@link AppClock#advance} (tests) */
    public record ClockSettings(String fixedAt) {}
}
