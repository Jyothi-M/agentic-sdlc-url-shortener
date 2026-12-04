# Final engineering summary

This is the reviewer's entry point. It covers the plan and rationale, what was built, how each core requirement of the
assignment is met, how the work was validated, the risks and trade-offs, the assumptions, and the known limitations.
Details live in the linked documents; this file says where.

| Deliverable | Where |
|---|---|
| Working prototype, runnable end to end | [`service/`](../service/) (Layer 1) and [`orchestrator/`](../orchestrator/) (Layer 2); setup below |
| Architecture overview | [orchestrator/docs/ARCHITECTURE.md](../orchestrator/docs/ARCHITECTURE.md), [service/docs/DECISIONS.md](../service/docs/DECISIONS.md) |
| Three scenarios: greenfield, brownfield, ambiguous | [docs/SCENARIOS.md](SCENARIOS.md), with run reports and audit trails in [docs/scenarios/](scenarios/) |
| Setup instructions | [Setup](#setup) below; [service/README.md](../service/README.md); [orchestrator/README.md](../orchestrator/README.md) |
| Testing approach, limitations and trade-offs | [Validation](#validation-and-testing), [Risks and trade-offs](#risks-and-trade-offs), [Limitations](#limitations) |

## 1. Plan and rationale

The assignment asks for two things: a URL shortener, and an **agentic system that carries a requirement through the
SDLC to a reviewable engineering outcome**. The orchestration is the critical differentiator, so the plan put most of
the design effort there and kept the target service deliberately conventional.

1. **Layer 1, the target service** (`service/`): a production-style URL shortener built in small, reviewed PRs
   (#1–#8). It is small, modular and well tested on purpose, because an agent will change it. Two features, custom
   aliases and link expiry, were **left out on purpose** and reserved as brownfield work for the agents, with the
   schema already prepared (`short_code VARCHAR(32)`, nullable `expires_at`).
2. **Monorepo and baseline** (#9): Layer 1 moved into `service/` with history kept (84 pure renames). The tag
   `v1.1-layer1` is the fixed baseline every orchestrated run branches from, so the scenarios are independent and
   reproducible.
3. **Layer 2, the orchestrator** (`orchestrator/`): designed first as a document (#10), then built in reviewable PRs:
   the dashboard (#11), the engine core with fake agents (#12), the real agents and git workspace (#13), and a fix
   found by the first real ambiguous run (#14).
4. **Real runs**: the three scenarios run with real headless Claude Code agents against `service/`, each ending in a
   pull request that a human reviews and that only a human can merge.

**Why build the engine rather than use Temporal, Camunda or LangGraph:** orchestration is what is being assessed, so
it should be visible and testable in this codebase. Postgres-persisted state gives the resumability and audit those
tools provide without hiding the logic. (Full decision table: ARCHITECTURE.md §20.)

**Why Java/Spring Boot for both layers:** one stack, one set of conventions (package by feature, records,
`ProblemDetail` errors, Flyway, Testcontainers), and every line is defensible in review.

## 2. What was built

### Layer 1: URL shortener (`service/`)

Spring Boot 3.5, Java 21, PostgreSQL 16 (Flyway), Redis 7.

- **APIs:** create a link, look it up, redirect (`302` + `Cache-Control: no-store`, so every click is counted), click
  stats. OpenAPI/Swagger with examples, RFC 7807 `ProblemDetail` errors.
- **Short codes:** 7-character random base62 from `SecureRandom` (not enumerable); a `UNIQUE` constraint is the source
  of truth, with 3 attempts on collision, each in its own transaction (a failed insert aborts a Postgres transaction).
- **Analytics:** clicks recorded asynchronously on a bounded executor, so a failure never breaks a redirect; client IPs
  stored only as HMAC-SHA256 with a server secret (a plain hash of IPv4 is brute-forceable); startup refuses the dev
  secret outside `local`/`test`.
- **Reliability:** Redis cache-aside on the redirect path only, caching a small JSON record (never the JPA entity);
  Redis errors fall through to Postgres; readiness ignores Redis (reported `DEGRADED`, not `DOWN`).
- **Abuse control:** Bucket4j per-IP token bucket on link creation, buckets in a bounded, expiring Caffeine cache.
- **Delivery:** multi-stage Dockerfile (non-root, layered jar, health check), Docker Compose for the whole system,
  smoke-test script, CI on every PR.

Decisions, alternatives and limitations: [service/docs/DECISIONS.md](../service/docs/DECISIONS.md).

### Layer 2: SDLC orchestrator (`orchestrator/`)

A plain-English requirement goes through an explicit DAG of stages declared in
[`workflows/sdlc.yml`](../orchestrator/src/main/resources/workflows/sdlc.yml):

```text
intake → ambiguity-check ─(questions?)→ human clarifies → re-plan
       → impact-analysis → design → design-approval (human, when high impact)
       → implementation → [ tests | docs | policy-scan ]  (parallel, separate worktrees)
       → join (merge in fixed order) → validation (./mvnw verify) → release-readiness (draft PR)
       → final-approval (human) → PR ready for review; merging stays human
```

- **Engine:** bounded executor runs every `READY` stage concurrently; joins wait for all dependencies; every
  transition is persisted (row lock + transaction) before anything external happens, so runs resume after a restart.
- **Agents:** every model stage runs headless Claude Code (`claude -p`) with per-stage tool profiles (read-only for
  analysis; edits plus `./mvnw` for code), a deny-list (`git push`, `gh`, `curl`, web), and credentials scrubbed from
  the environment. Output must be a JSON block matching the stage's schema, or the attempt fails with reasons the
  retry receives as feedback.
- **Workspace:** a git worktree per writing attempt, outside the repository; the orchestrator, never an agent,
  commits, pushes `sdlc/*` branches and opens draft PRs.
- **Human interface:** web dashboard (live DAG, approvals, clarifications, audit chain verification, metrics), REST
  API, a CLI, and a Markdown run report per run.

## 3. Core requirements → how they are met

| # | Assignment requirement | How it is met | Evidence |
|---|---|---|---|
| 1 | **Requirement understanding** | `intake` normalizes the requirement into a spec and must declare every interpretation it chose (`stated` / `clarified` / `inferred`); `ambiguity-check` compares the **raw requirement** with that spec and pauses the run with questions when scope or behaviour was guessed. | Scenario 3; `ClaudeCodeAgentTest`; PR #14 |
| 2 | **Task decomposition** | `impact-analysis` and `design` produce a task breakdown with dependencies; the DAG itself sequences the work, with parallel tests/docs/policy branches and an explicit join. | Run reports in `docs/scenarios/`; `ParallelIT` |
| 3 | **Codebase reasoning (brownfield)** | `impact-analysis` names impacted modules, APIs, schema, cache and data flows, and flags `schemaMigration`, `security` and `newDependency`, which drive human approval. Agents read `service/CLAUDE.md`, which records the codebase's rules and known traps (e.g. cache TTL must not outlive expiry). | Scenario 2 impact report; Scenario 1 flags |
| 4 | **Workflow orchestration** | Explicit validated DAG; entry/exit gates; parallel paths with synchronization; versioned artifacts and decision lineage; approvals bound to artifact versions; bounded retries → fallback agent → rollback in reverse order; safe-stop (stop, kill switch, budgets); policy guardrails; hash-chained audit; metrics (success rate, retries, rollbacks, MTTR, latency); re-planning by generation. | [orchestrator/REQUIREMENTS.md](../orchestrator/REQUIREMENTS.md) R1–R16 with the test that proves each; real runs in SCENARIOS.md |
| 5 | **Engineering output** | Production-style code in both layers; OpenAPI; Flyway schemas; unit and Testcontainers integration tests; module READMEs, decisions and requirements docs. Agent-written changes pass the same CI. | PR #15 (agent output); CI on every PR |
| 6 | **Validation and risk control** | Policy gates on every diff (only `service/**`, no edits to applied migrations, no secrets, diff size, new dependencies need approval); `./mvnw verify` as a gate with failures fed back to implementation; release checklist and risk summary in every agent PR. | `PolicyIT`, `GitDiffPoliciesIT`; PR #15 checklist |
| 7 | **Controlled autonomy** | Agents execute within tool and path boundaries; humans answer clarifications, approve high-impact designs and the final result, and merge. There is no merge endpoint. | Dashboard; audit trails (`human:<name>` actors) |
| 8 | **Final engineering summary** | This document. | |

## 4. Validation and testing

| Layer | Approach | Size |
|---|---|---|
| `service/` | Unit tests for logic; `@SpringBootTest` integration tests against **real PostgreSQL and Redis** via Testcontainers (no H2). Edge cases tested: collision retries against real Postgres, Redis paused mid-test (redirects still `302`), raw IP never reaching the DB, rate-limit `429` with `Retry-After`. | 107 tests in 21 classes |
| `orchestrator/` | Deterministic engine tests: injected clock, latches instead of sleeps, scripted fake agents. Real agents and git tested against stub `claude`, `mvnw` and `gh` scripts, a temporary repository and a local bare remote, including killing a hung agent's whole process tree and an end-to-end requirement → draft PR. | 112 tests in 26 classes |
| CI | GitHub Actions runs `./mvnw verify` for each module on every PR. Branch-per-change, PR review before merge. | |
| Real runs | The three scenarios, run with real Claude Code against `service/`. These also found real defects, fixed with tests (see below). | [SCENARIOS.md](SCENARIOS.md) |

**What the real runs found and how it was handled** (the strongest validation evidence):

1. **Silent scope narrowing** (first ambiguous run): intake picked one meaning of "customize their links" and the
   ambiguity check, seeing only the narrowed spec, asked nothing. The run was safe-stopped; PR #14 made intake declare
   its interpretations (enforced by the output schema, not only the prompt) and made the ambiguity check compare the
   raw requirement with the spec. The re-run asked the right questions.
2. **Provider usage limit mid-run**: the `tests` stage failed three times, retries ran out, and the orchestrator rolled
   back every finished stage cleanly, leaving nothing behind. Correct and safe, but wasteful; see limitation 1.
3. **CI infrastructure flake**: the agent PR's CI failed on Maven Central `HTTP 429` before compiling. Diagnosed from
   the job log and re-run; the orchestrator's own validation stage had already run `./mvnw verify` on the same commit.

## 5. Risks and trade-offs

| Area | Choice | Trade-off |
|---|---|---|
| Orchestration | Own engine on Postgres | Visible, testable logic and audit; but more code to own than adopting Temporal or similar. `RunEngine` is the one coordinator (about 1,100 lines); re-planning and rollback would be split out first. |
| Concurrency | In-process bounded executor, run-row locks | Simple and correct for one instance; multiple instances need leader election or a work queue (persist-then-act makes that straightforward). |
| Agent isolation | Tool allow/deny lists, scrubbed env, worktrees outside the repo, orchestrator-only push | Strong boundaries without a container sandbox; a production setup would add a container or VM per agent. |
| Approvals | Bound to the artifact versions shown (`409` if superseded) | Prevents approving something that changed underneath; costs a re-review after every re-plan. |
| Agent PRs | Left open; every run branches from `v1.1-layer1` | Scenarios stay independent and reproducible; the PRs would need rebasing before merge into a moving `main`. |
| Redirect latency | Cache-aside with Redis timeouts | A Redis outage adds about 1 s per redirect (read and write timeouts); a circuit breaker is the fix. |
| Rate limiting | Per-instance, per-IP | N instances give N× the limit; IPv6 /64 rotation and shared NAT are known weaknesses (documented). |

## 6. Assumptions

- Single orchestrator instance; the target repository is this one, at `v1.1-layer1`.
- No authentication in either layer; actors identify themselves with `X-Actor` (recorded, not verified).
- Real runs need the Claude Code CLI logged in, `gh` authenticated, and Docker.
- Requirements are features or fixes to `service/`, not whole new systems.
- Agent cost is bounded by `max-agent-calls` and `--max-turns`; tokens and `total_cost_usd` are recorded per attempt,
  but there is no money budget yet.

## 7. Limitations

1. **Provider limits are treated as ordinary failures.** A usage-limit error consumes retries and ends in rollback.
   It should be classified as transient: pause the run and resume after the provider's reset time without spending
   retry budget.
2. **Single instance** (see above); no authentication or authorization on the APIs or dashboard.
3. **Agent sandboxing** is tool- and path-based, not a container per agent.
4. **No money budget** per run, only call and turn limits.
5. **Service limitations** (per-instance rate limits, IPv6 /64, ~1 s redirects during a Redis outage, public stats):
   see [service/docs/DECISIONS.md](../service/docs/DECISIONS.md#limitations-and-trade-offs).

## Setup

Prerequisites: Java 21, Docker. For real orchestrated runs also the Claude Code CLI (logged in) and the GitHub CLI
(`gh auth status`).

```bash
# Layer 1: the service
cd service
echo "IP_HASH_SECRET=$(openssl rand -hex 32)" > .env
docker compose up --build            # http://localhost:8080, Swagger UI at /swagger-ui.html
scripts/smoke-test.sh                # in another terminal

# Layer 2: the orchestrator (fake agents by default, no Claude needed)
cd orchestrator
docker compose up -d                 # Postgres on 5433
./mvnw spring-boot:run               # dashboard at http://localhost:8081/

# Real runs: headless Claude Code agents and draft PRs
AGENTS_PROVIDER=claude-code WORKSPACE_PROVIDER=git ./mvnw spring-boot:run
scripts/sdlc start "Links should be able to expire."

# Tests (either module)
./mvnw verify                        # unit + Testcontainers integration tests
```
