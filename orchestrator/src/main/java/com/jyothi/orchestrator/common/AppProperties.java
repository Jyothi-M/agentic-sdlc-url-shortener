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

    /** {@code fake} until the headless Claude Code agents land; then {@code claude}. */
    public record Agents(@DefaultValue("fake") String provider) {}

    /** {@code fake} (in-memory) until the git implementation lands; then {@code git}. */
    public record Workspace(@DefaultValue("fake") String provider) {}

    /** @param fixedAt when set, time stands still at this instant and only moves via {@link AppClock#advance} (tests) */
    public record ClockSettings(String fixedAt) {}
}
