# Orchestrator requirements

Layer 2 of the take-home: an agentic SDLC orchestrator. This file maps each **core requirement of the assignment**
to how the design meets it, where it lives, and how it will be proven. Design details:
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) (§ numbers below refer to it).

**Status:** implemented. The engine runs with real headless Claude Code agents (`app.agents.provider=claude-code`)
and a real git workspace with draft PRs through `gh` (`app.workspace.provider=git`); engine tests use the scripted
fakes, and the real implementations are tested against stub `claude`, `mvnw` and `gh` executables and throwaway git
repositories. "Proven by" names the tests in `src/test/java`; most ITs are in `…/it/`.

## Goal

Given a plain-English requirement, produce a **draft pull request that changes only `service/**`**, branched from
**`v1.1-layer1`**. Getting there means driving the requirement through an explicit DAG of SDLC stages.
Agents do the work. Humans approve high-impact steps and the final result. **Merging stays human.**

## Core requirements → how we meet them

| # | Requirement | How it's met | Where | Proven by |
|---|---|---|---|---|
| R1 | **Explicit dependency graph** | Stages and `dependsOn` are declared in YAML and validated at startup: unique ids, known dependencies, agents and gates, acyclic, a single entry. Runs pin the workflow version. | `workflow/`, `workflows/sdlc.yml`, §2–3 | `SdlcWorkflowFileTest`, `WorkflowValidatorTest` |
| R2 | **Entry and exit gates** | `entryGates` checked before the agent and `exitGates` after it, as named, reusable checks. A failing gate fails the attempt, and its findings go to the next attempt as feedback. | `gate/`, §2, §4 | `RetryFallbackIT.failingExitGateFailsTheAttemptAndItsFindingsAreFeedbackForTheRetry`; `ClaudeCodeAgentTest.invalidJsonFailsTheAttemptWithAReasonForTheRetry` (invalid agent output fails the attempt with reasons) |
| R3 | **Parallel paths with synchronization** | `tests`, `docs` and `policy-scan` become `READY` together and run concurrently on a bounded executor, each in its own worktree with a disjoint write scope. `join` waits for all three and merges them in a fixed order. | `run/` scheduler, `workspace/`, §3, §5 | `ParallelIT`; `GitWorkspaceIT.parallelWorktreesMergeInAFixedOrderOntoTheRunBranch`, `…overlappingChangesAreAConflict` (real worktrees) |
| R4 | **Cross-stage context** | Stages share data only through versioned artifacts. `StageContext` carries the latest valid version of every ancestor artifact plus feedback (gate findings, rejections, validation failures). | `artifact/`, `agent/`, §6 | `HappyPathIT.implementationSeesTheLatestApprovedDesignVersion`, `ReplanIT` (implementation sees design v2) |
| R5 | **Decision lineage** | Decisions (type, actor, rationale) link input artifact versions to output versions. Artifacts are content-hashed and immutable, and the report renders the lineage. | `artifact/`, `report/`, §6 | `HappyPathIT.lineageWalksFromThePullRequestBackToTheRequirement` |
| R6 | **Human approval for high-impact actions** | `requiresApproval: always \| when-high-impact \| never`. High impact (schema migration, security, new dependency) gates `design-approval`. An undeclared new dependency gates `policy-scan`. `final-approval` is always required. Approvals bind to the artifact versions shown. There's no merge path. | `approval/`, §10 | `HappyPathIT` (skipped), `ReplanIT.highImpactDesignWaits…` (waits, stale `409`), `PolicyIT` (undeclared dependency), `ApiIT` |
| R7 | **Bounded retries** | Per-stage `maxAttempts` with exponential backoff and jitter, plus run-wide `max-retries`. Hard policy violations aren't retried. | `run/`, §8 | `RetryFallbackIT`, `FailureHandlingTest` |
| R8 | **Fallback** | `fallbackAgent` gets one attempt after retries are exhausted (implementation: a conservative Claude Code profile), recorded as a `FALLBACK` decision. | `run/`, `agent/`, §8 | `RetryFallbackIT.primaryAlwaysFailsAndTheFallbackSucceeds`; `ClaudeCodeAgentTest.conservativeFallbackPromptAsksForTheSmallestDiff` |
| R9 | **Rollback** | Idempotent, audited compensations run in reverse topological order: close the PR, delete branches, reset or drop worktrees. History is never deleted. A compensation that keeps failing sets `cleanupRequired`. | `run/`, `workspace/`, §8 | `RollbackIT` (reverse order, PR closed, reject-abort, `cleanupRequired`); `GitWorkspaceIT.rollbackClosesThePrDeletesBranchesAndDropsWorktreesIdempotently`; `RealAgentsEndToEndIT.rejectWithAbortClosesThePrAndDeletesTheBranch` |
| R10 | **Safe-stop** | The stop endpoint, a global kill switch, and budgets (wall time excluding human wait, agent calls, retries, re-plans), all checked before every dispatch. Running agents are cancelled (process tree killed), then rollback, then `HALTED`. | `run/`, §9 | `SafeStopIT` (stop, kill switch, agent-call/retry/wall-time budgets, human-wait and attempt timeouts); `ClaudeCodeAgentTest.timeoutKillsTheWholeProcessTree`, `…cancellationInterruptsAndKillsTheProcessTree` |
| R11 | **Policy guardrails** | Implemented as gates: only `service/**` and the stage's write scope may change, no edits to applied Flyway migrations, no secrets in diffs, a maximum diff size, and new dependencies need approval. Agents also run with restricted tools and can't push. | `policy/`, §11 | `PolicyTest` (fixture diffs), `PolicyIT`, `GitDiffPoliciesIT` (real git diffs), `GitWorkspaceIT.diffComesFromGit…`, `ClaudeCodeAgentTest.codeProfileMayEditAndRunMavenWrapperButNeverPush` |
| R12 | **Audit-grade traceability** | Append-only `audit_event`, SHA-256 hash-chained per run. The head hash and count are stored on the run, which catches truncation. A DB trigger blocks UPDATE and DELETE. `GET …/audit/verify` checks the chain. | `audit/`, §14 | `AuditChainTest`, `AuditIT`; `RealAgentsEndToEndIT` (Claude Code usage and cost in `AGENT_CALL` events) |
| R13 | **Metrics** | Micrometer meters plus `GET /api/v1/metrics/summary`, computed from persisted data: success rate, retries, fallbacks, re-plans and rollbacks per run, MTTR, end-to-end latency (with and without human wait), per-stage p50/p95. | `metrics/`, §15 | `MetricsIT`, `MetricsCalculatorTest` |
| R14 | **Dynamic re-planning** | A new upstream artifact version (clarification answer, design feedback, validation failure, final-approval feedback) invalidates the re-plan root and its descendants. They re-run as a new generation; unaffected stages keep their results; bounded by `max-replans`. | `run/`, §7 | `ReplanIT` |
| R15 | **Agents execute, humans approve** | Agents: every model agent is headless Claude Code (`claude -p`): `claude-code-analysis` (read-only analysis), `claude-code` (worktree edits), `claude-code-conservative` (fallback); plus deterministic built-ins. No Claude API key. Humans use the web dashboard, the REST API, the CLI, and the Markdown run report. | `agent/`, `approval/`, `report/`, §12, §16 | `HappyPathIT` with `FakeAgent`; `ClaudeCodeAgentTest` (stub `claude`); `RealAgentsEndToEndIT` (real `GitWorkspace` + stub `claude`/`mvnw`/`gh`: requirement → draft PR → ready for review); `SdlcCliTest` |
| R16 | **Resumability** | State is persisted after every transition (persist-then-act). On restart, interrupted attempts are failed and retried, and waiting stages keep waiting. | `run/`, §5 | `RestartIT` |

## Non-functional requirements

- **NFR-1 Determinism:** given the same scripted agents, a run produces the same transitions, so tests make no
  real API calls and never sleep.
- **NFR-2 Isolation:** a run never modifies the orchestrator's own checkout or anything outside `service/**` in
  its branch. Worktrees live outside the repository.
- **NFR-3 Security:** credentials come only from env vars. They never appear in artifacts, prompts, audit events or
  reports. Secret findings record the rule and location, never the value.
- **NFR-4 Operability:** Actuator health, Micrometer metrics, ProblemDetail errors, OpenAPI docs.
- **NFR-5 CI:** `./mvnw verify` with Testcontainers in the `orchestrator` CI job, independent of the `service` job.

## Assumptions

1. **Single instance.** Concurrency comes from a bounded in-process executor. Persist-then-act and run-row
   locking keep a later move to multiple instances straightforward, but it isn't designed in detail.
2. **The target is this repository**, at `v1.1-layer1`. `v1.0-layer1` predates the `service/` layout and isn't
   used as a baseline.
3. **No authentication.** Actors identify themselves with an `X-Actor` header, which is recorded, not verified.
   Real deployments would put the API behind SSO.
4. **Draft PRs only.** Final approval marks the PR ready for review. A human merges after CI passes.
5. **Requirements are small brownfield changes to `service/`**, such as custom aliases or link expiry; this isn't
   a general project generator.
6. **Agent cost** is bounded by `max-agent-calls` and each call's `--max-turns`. Tokens and `total_cost_usd` are
   recorded per attempt and audited, but there's no money budget yet.
7. **Real runs** need the `claude` CLI logged in, `gh` authenticated for the repository, and Docker (validation runs
   the service's Testcontainers tests). The orchestrator pushes only `sdlc/*` branches and opens draft PRs to `main`.

## Open questions

1. **Stage scope:** should `tests` and `docs` be allowed to touch `service/src/main/**` when they find a bug, or
   must they send feedback to implementation (a re-plan) instead? Current design: they send feedback.
2. **Policy-scan approval context:** can a `policy-scan` approval also cover a dependency's *version*, or only its
   presence? Current design: groupId:artifactId presence.
3. **Run reports:** should example reports be committed (e.g. `docs/examples/`)? Current design: generated
   reports are git-ignored; a curated example will be committed with the end-to-end demo.
