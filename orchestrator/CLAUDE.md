# CLAUDE.md

Guidance for Claude Code (and any agent) working in `orchestrator/`, the Layer 2 module of this monorepo
(see `../CLAUDE.md` for the repository layout and rules). **Paths and commands below are relative to
`orchestrator/`;** CI is defined in `../.github/workflows/ci.yml` (job `orchestrator`).

> Agents **run by** the orchestrator never work here: they may modify only `service/**`. This file is for
> humans and agents **building** the orchestrator.

## Project context

Agentic SDLC orchestrator: **Layer 2** of a take-home assignment. It takes a plain-English requirement and drives
it through a **DAG of SDLC stages** (intake → ambiguity-check → impact-analysis → design → design-approval →
implementation → tests ∥ docs ∥ policy-scan → join → validation → release-readiness → final-approval), producing a
**draft PR that changes only `service/**`**, branched from the baseline tag **`v1.1-layer1`**.
Agents execute; humans approve at checkpoints; merging always stays human.

Grading focuses on **orchestration**, so the engine must stay explicit, deterministic and testable. That covers:
- the dependency graph and its gates;
- parallel paths and joins;
- lineage;
- approvals;
- retries, fallback, rollback and safe-stop;
- guardrails;
- audit and metrics;
- re-planning.

Read first:
- `docs/ARCHITECTURE.md`: the design, with diagrams. It's the source of truth for behaviour.
- `REQUIREMENTS.md`: each assignment requirement and how it's met.
- `src/main/resources/workflows/sdlc.yml`: the DAG.

**Status:** implemented: engine (workflow, scheduler, failure handling, safe-stop, re-plan, gates/policies,
approvals, audit, metrics, report, API), headless Claude Code agents (`agent/claude/`, prompts in
`src/main/resources/prompts/`), the git workspace with draft PRs via `gh` (`workspace/git/`), and the CLI
(`scripts/sdlc`). `FakeAgent`/`FakeWorkspace` stay the defaults and what engine tests use.

## Tech stack

- Java 21, Spring Boot 3.5.x, Maven wrapper
- PostgreSQL 16 (all state, artifacts, decisions, audit), schema managed by **Flyway**; JPA `ddl-auto: validate`
- Jackson YAML for the workflow definition
- Micrometer (Actuator) for metrics
- springdoc-openapi for API docs
- **Testcontainers** for integration tests (real Postgres; no H2)
- Agents: **headless Claude Code (`claude -p`) for every model stage**, no Claude API and no API-key dependency;
  real or fake selected by `app.agents.provider` (`fake` | `claude-code`) / `app.workspace.provider` (`fake` | `git`);
  `fake` is the default

## Commands

```bash
docker compose up -d                  # Postgres on localhost:5433 (service/ uses 5432)
./mvnw spring-boot:run                # run on http://localhost:8081 (service/ uses 8080)
./mvnw verify                         # compile + unit + integration tests (needs Docker for Testcontainers)
```

Dashboard: `http://localhost:8081/` (static files in `src/main/resources/static/`, see `docs/ARCHITECTURE.md` §16) ·
Swagger UI: `http://localhost:8081/swagger-ui.html` · OpenAPI JSON: `/v3/api-docs`

## Architecture: package by feature

```
com.jyothi.orchestrator
├── workflow/   YAML DAG definition + startup validation
├── run/        engine: state machines, scheduler, re-plan, retry/fallback/rollback, safe-stop, run API
├── agent/      Agent, StageContext, AgentResult; headless Claude Code, built-in agents, fakes
├── gate/       entry/exit gate framework
├── policy/     guardrails, implemented as gates
├── artifact/   versioned artifacts (content hash), decisions, lineage
├── approval/   approve / reject / clarify / stop API
├── workspace/  git worktrees, merge, push, draft PR, compensations
├── audit/      append-only hash-chained audit log + verify API
├── metrics/    Micrometer meters + summary API
├── report/     Markdown run report (runs/<runId>.md)
└── common/     ProblemDetail errors, app.* config records, clock, ids
```

Rules:
- Each package's `package-info.java` states what it may depend on, and that list is binding.
  `common/` depends on nothing. `run/` never depends on `approval/`, `metrics/` or `report/`: they call into it or
  listen to its Spring events. No cycles.
- A feature package owns its controller, service, repository, entity and DTOs. Don't add top-level `controller/`,
  `service/` or `repository/` layers.
- Controllers are thin. Use records for DTOs, events, `StageContext`, `AgentResult` and config. No Lombok.

## Key decisions (do not change without updating this file, REQUIREMENTS.md and docs/ARCHITECTURE.md)

| Decision | Choice | Why |
|---|---|---|
| Engine | Own DAG engine on Postgres, no workflow framework | Orchestration is what's assessed; it must be visible and testable here. |
| Workflow | Declared in `workflows/sdlc.yml`; validated at startup (unique ids, known deps/agents/gates, acyclic, `writeScope` ⊆ `service/**`, rework targets are ancestors). Runs pin the version. | A broken graph never runs, and editing the YAML never changes a run in flight. |
| State | Run states `CREATED, RUNNING, AWAITING_APPROVAL, AWAITING_CLARIFICATION, SUCCEEDED, FAILED, HALTED, ROLLED_BACK`. Stage states `PENDING, READY, RUNNING, AWAITING_APPROVAL, SUCCEEDED, FAILED, SKIPPED, INVALIDATED, ROLLED_BACK`. Transitions follow an explicit table; illegal ones throw. | Predictable, testable behaviour. |
| Persistence | **Persist-then-act** after every transition, under a run-row lock. Agents run outside transactions. | Resumable after a crash, with one source of truth. |
| Scheduling | `READY` stages run on a bounded executor (`app.scheduler.max-parallel-stages`). Joins wait for all deps. | Real parallelism, with backpressure instead of failures. |
| Isolation | Fresh git worktree per writing stage and attempt; parallel stages have disjoint `writeScope`s; `join` merges in a fixed order. | Concurrent agents can't collide, and every retry starts clean. |
| Lineage | Artifacts are immutable versions with a SHA-256 hash; decisions link input versions to output versions. | Every PR line traces back to a requirement, design and actor. |
| Re-plan | A new artifact version invalidates the re-plan root and its descendants (generation + 1); history is kept; bounded by `max-replans`. | Redoes only what changed. |
| Failure | Bounded retries with backoff → fallback agent (once) → optional re-plan → rollback (reverse-topological compensations) → `FAILED`. Hard policy violations skip retries. | Bounded effort, clean exit. |
| Safe-stop | Stop endpoint, kill switch, budgets (wall time excluding human wait, agent calls, retries, re-plans) → cancel agents → rollback → `HALTED`. | A runaway run can always be stopped. |
| Approvals | `requiresApproval: always \| when-high-impact \| never`. High impact = schema migration, security or new dependency. Approvals bind to the artifact versions shown (`409` if stale). **No merge endpoint**. | High-impact and outward-facing actions stay with humans. |
| Guardrails | Gates: only `service/**` (and the stage's `writeScope`); no edits to migrations that exist at the base ref; no secrets; max diff size; new dependencies need approval. | Enforced by code, not by prompts. |
| Audit | `audit_event`: append-only, SHA-256 hash chain per run, head hash and count stored on the run, `GET …/audit/verify`. | Tamper-evident, audit-grade traceability. |
| Secrets | Agent and GitHub credentials come only from env vars. They never appear in artifacts, prompts, audit events or reports. Matched secret values are never stored. | Audit data is shareable. |

## Conventions for changes

- **Never edit an applied Flyway migration.** Add a new `V<n>__description.sql` in `src/main/resources/db/migration/`.
- **Every engine behaviour gets a test.** Use unit tests for transition tables, validation, policies and hashing.
  Use Testcontainers ITs that drive whole runs with **scripted fake agents** against a throwaway git repo.
  Never call real Claude Code or GitHub in tests: test the real implementations against stub executables
  (`claude`, `mvnw`, `gh`) and a temp repo with a local bare remote (`testsupport/GitFixture`).
- **Time:** use the injected `Clock` for all time (backoff, budgets, timeouts, metrics). Don't sleep in tests;
  advance a test clock or use Awaitility.
- **Configuration:** goes under `app.*` in `application.yml`, bound to `@ConfigurationProperties` records.
  Secrets come from environment variables.
- **Errors:** return RFC 7807 `ProblemDetail` via a single `@RestControllerAdvice` in `common/`. Feature packages
  throw subclasses of `ErrorResponseException`.
- **Workflow changes:** a change to `sdlc.yml` must keep `SdlcWorkflowFileTest` (and, later, the startup validator)
  green, and update the DAG diagram and stage table in `docs/ARCHITECTURE.md`.
- **Done:** keep `./mvnw verify` green before considering a task done.
