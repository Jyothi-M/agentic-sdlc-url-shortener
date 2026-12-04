# Orchestrator architecture

Layer 2 of the take-home: an **agentic SDLC orchestrator**. It takes a plain-English requirement (for example
*"links should be able to expire"*) and drives it through a **DAG of SDLC stages**: analysis, design,
implementation, tests, docs, policy checks, validation, release. The result is a **pull request that changes only
`service/**`** in this repository. **Agents execute; humans approve** at checkpoints, and merging always stays human.

The grading focuses on orchestration, so the engine is explicit and inspectable. Requirement-by-requirement
mapping: [../REQUIREMENTS.md](../REQUIREMENTS.md). Conventions: [../CLAUDE.md](../CLAUDE.md).

> **Status:** implemented end to end. The engine (§2–§11, §14–§17) runs with real headless Claude Code agents
> (§12, `app.agents.provider=claude-code`) and a real git workspace with draft PRs through `gh`
> (§13, `app.workspace.provider=git`). The defaults stay `fake` (scripted `FakeAgent`, in-memory `FakeWorkspace`):
> that's what the engine tests use, and it needs no model, credentials or git.

## Contents

1. [Components](#1-components)
2. [Workflow definition](#2-workflow-definition)
3. [The SDLC DAG](#3-the-sdlc-dag)
4. [Run and stage state machines](#4-run-and-stage-state-machines)
5. [Scheduling, concurrency and persistence](#5-scheduling-concurrency-and-persistence)
6. [Context, artifacts, decisions and lineage](#6-context-artifacts-decisions-and-lineage)
7. [Dynamic re-planning](#7-dynamic-re-planning)
8. [Failure handling: retry, fallback, rollback](#8-failure-handling-retry-fallback-rollback)
9. [Safe-stop: kill switch and budgets](#9-safe-stop-kill-switch-and-budgets)
10. [Human checkpoints](#10-human-checkpoints)
11. [Policy guardrails](#11-policy-guardrails)
12. [Agents](#12-agents)
13. [Workspace: git, worktrees, PRs](#13-workspace-git-worktrees-prs)
14. [Audit trail](#14-audit-trail)
15. [Metrics](#15-metrics)
16. [Human interface: dashboard, API, CLI, run report](#16-human-interface-dashboard-api-cli-run-report)
17. [Data model](#17-data-model)
18. [Code structure](#18-code-structure)
19. [Testing strategy](#19-testing-strategy)
20. [Design decisions and alternatives](#20-design-decisions-and-alternatives)

---

## 1. Components

```mermaid
flowchart LR
    human([Human<br/>dashboard / CLI / curl])
    subgraph orch["orchestrator (Spring Boot, :8081)"]
        api["REST API + web dashboard<br/>runs, approvals, audit, metrics"]
        engine["Run engine<br/>state machines, re-planning,<br/>retry / fallback / rollback"]
        sched["Scheduler<br/>bounded executor"]
        gates["Gates + policy guardrails"]
        agents["Agents<br/>Fake | headless Claude Code"]
        ws["Workspace<br/>git worktrees, merge, PR"]
        audit["Audit log<br/>hash-chained"]
        metrics["Metrics<br/>Micrometer + summary"]
        report["Run report writer"]
    end
    pg[("PostgreSQL :5433<br/>runs, stages, artifacts,<br/>decisions, audit")]
    repo[("This repo<br/>baseline v1.1-layer1<br/>changes: service/** only")]
    claude[(claude -p)]
    gh[(GitHub<br/>draft PR)]
    md[/"orchestrator/runs/&lt;runId&gt;.md"/]

    human --> api --> engine
    engine <--> sched
    sched --> agents
    engine --> gates
    agents --> claude
    agents --> ws
    gates --> ws
    ws --> repo
    ws --> gh
    engine --> pg
    engine --> audit --> pg
    engine -. events .-> metrics
    engine -. events .-> report --> md
```

## 2. Workflow definition

The workflow lives in YAML ([`workflows/sdlc.yml`](../src/main/resources/workflows/sdlc.yml)) and is
**validated at startup**. An invalid workflow stops the application from starting.

| Field | Meaning |
|---|---|
| `id` | Unique stage id. |
| `dependsOn` | Stages that must be `SUCCEEDED` or `SKIPPED` first. More than one makes the stage a **join**. |
| `agent` | Who executes the stage: an `Agent` bean (`claude-code-analysis`, `claude-code`, `claude-code-conservative`: headless Claude Code, or scripted fakes under the same names), a built-in action (`builtin:merge`, `builtin:mvn-verify`, `builtin:policy-scan`), or `none` for pure human checkpoints. |
| `entryGates` / `exitGates` | Named checks run before the agent and after it returns. A failing gate fails the attempt (§8). |
| `retry` | `maxAttempts` (including the first) and exponential `backoff` (`initial`, `multiplier`, `max`) with jitter. |
| `fallbackAgent` | Tried **once** after the primary agent's attempts are exhausted. |
| `requiresApproval` | `always`, `when-high-impact` or `never` (§10). |
| `timeout` | Per attempt. On expiry the agent is cancelled and the attempt fails. |
| `rollback` | Compensation run if the run rolls back: `reset-worktree`, `drop-worktree`, `close-pr-and-delete-branch` or `none`. |
| `writeScope` | Paths the stage may change, always a subset of `app.target.allowed-paths` (`service/**`). |
| `reworkTarget` | For approval stages: where "reject with feedback" re-plans from. |
| `onFailure.replanFrom` | Feed a failure report back to an upstream stage instead of failing the run (bounded by `max-replans`). |
| `feedbackArtifact` | For approval stages: the artifact key a "reject with feedback" creates (default `<id>-feedback`). |
| `afterAgent` | A built-in action run after a successful agent, before the exit gates (`builtin:open-draft-pr`). |

**Startup validation** checks that:
- ids are unique;
- every `dependsOn` entry exists;
- the graph is **acyclic** (Kahn's algorithm), with a single entry;
- every agent, gate and rollback action is a known bean;
- `writeScope` ⊆ `allowed-paths`;
- `reworkTarget` and `replanFrom` are ancestors of their stage, so feedback loops are re-plans, never graph cycles;
- the `defaults` are merged in.

Each run **pins the workflow version** it started with, so editing the YAML never changes a run in flight.

## 3. The SDLC DAG

```mermaid
flowchart TD
    intake["intake<br/><i>claude-code-analysis</i>"] --> amb["ambiguity-check<br/><i>claude-code-analysis</i>"]
    amb -->|"open questions"| clar{{"human: answer<br/>(run AWAITING_CLARIFICATION)"}}
    clar -.->|"new clarifications version → re-plan"| amb
    amb --> impact["impact-analysis<br/><i>claude-code-analysis</i><br/>flags: schema / security / new dependency"]
    impact --> design["design<br/><i>claude-code-analysis</i>"]
    design --> dapp{{"design-approval<br/>when high impact, else SKIPPED"}}
    dapp -.->|"reject with feedback → re-plan"| design
    dapp --> impl["implementation<br/><i>claude-code</i>, fallback: conservative<br/>writeScope service/**"]

    impl --> tests["tests<br/><i>claude-code</i><br/>service/src/test/**"]
    impl --> docs["docs<br/><i>claude-code</i><br/>service/**/*.md"]
    impl --> scan["policy-scan<br/><i>builtin</i>, read-only<br/>approval if new dependency"]
    tests --> join(("join<br/>merge"))
    docs --> join
    scan --> join

    join --> val["validation<br/><i>builtin</i>: ./mvnw verify in service/"]
    val -.->|"failure report → re-plan"| impl
    val --> rr["release-readiness<br/>checklist + risk summary<br/>push branch + draft PR"]
    rr --> fa{{"final-approval<br/>always"}}
    fa -.->|"reject with feedback → re-plan"| impl
    fa --> done(["PR marked ready for review<br/>merging stays human"])

    classDef human fill:#fff3cd,stroke:#b58900
    classDef parallel fill:#e8f4fd,stroke:#2b7bb9
    class clar,dapp,fa human
    class tests,docs,scan parallel
```

| Stage | Depends on | Entry gates | Exit gates | Approval | Retry / fallback | Rollback |
|---|---|---|---|---|---|---|
| intake | none | requirement present | `requirement-spec` present and schema-valid | never | 3 attempts | none |
| ambiguity-check | intake | none | `ambiguity-report` present | human answers if questions | 3 | none |
| impact-analysis | ambiguity-check | no open clarifications | `impact-report` present and valid | never | 3 | none |
| design | impact-analysis | none | `design-doc` present | never | 3 | none |
| design-approval | design | none | none | **when high impact** (schema migration, security, new dependency) | n/a | none |
| implementation | design-approval | design approved or skipped, worktree clean | allowed paths, no applied-migration edits, no secrets, max diff size, compiles | never | 2, then `claude-code-conservative` | reset worktree |
| tests ∥ docs ∥ policy-scan | implementation | none | write scope, no secrets (tests, docs); no violations (scan) | scan: when an undeclared new dependency is found | 3 / 3 / 1 | drop worktree |
| join | tests, docs, policy-scan | none | merged cleanly | never | 1 | reset worktree |
| validation | join | none | build green | never | 1; on failure re-plan from implementation | none |
| release-readiness | validation | build green, policy clean | checklist present, PR open | never | 3 | close PR, delete branch |
| final-approval | release-readiness | none | none | **always** | n/a | none |

**High impact.** `impact-analysis` writes an `impact-report` with `highImpact: {schemaMigration, security,
newDependency}`, each with a rationale. It's recorded as a decision (§6). If any flag is true,
`design-approval` needs a human; otherwise it becomes `SKIPPED`, with the auto-skip recorded as a decision.
`policy-scan` re-checks the actual diff: a new dependency that the impact report didn't declare forces an approval there too.

**Parallel paths and synchronization.** `tests`, `docs` and `policy-scan` become `READY` together when
`implementation` succeeds, and run concurrently on the scheduler's executor. Each writing stage works in **its own
worktree** branched from the implementation commit, with a **disjoint `writeScope`**, so concurrent agents never
edit the same checkout. `join` waits for all three. It merges their commits onto the implementation commit in a
fixed order (tests, then docs); a conflict fails the join. `validation` then builds the merged result.

## 4. Run and stage state machines

### Run

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> RUNNING: scheduler picks the run up
    RUNNING --> AWAITING_CLARIFICATION: open questions and nothing else can run
    AWAITING_CLARIFICATION --> RUNNING: answer received - re-plan
    RUNNING --> AWAITING_APPROVAL: checkpoint reached and nothing else can run
    AWAITING_APPROVAL --> RUNNING: approved, or rejected with feedback - re-plan
    RUNNING --> SUCCEEDED: every stage SUCCEEDED or SKIPPED
    RUNNING --> FAILED: unrecoverable stage failure - after rollback
    RUNNING --> HALTED: stop, kill switch or budget exceeded - after rollback
    AWAITING_APPROVAL --> HALTED: stop, or human wait timed out
    AWAITING_CLARIFICATION --> HALTED: stop, or human wait timed out
    AWAITING_APPROVAL --> ROLLED_BACK: rejected with abort - after rollback
    RUNNING --> ROLLED_BACK: rejected with abort while other branches ran
    AWAITING_APPROVAL --> AWAITING_CLARIFICATION: derived state changes between checkpoints
    AWAITING_CLARIFICATION --> AWAITING_APPROVAL: derived state changes between checkpoints
    CREATED --> HALTED: kill switch or budget before the first dispatch
    SUCCEEDED --> [*]
    FAILED --> [*]
    HALTED --> [*]
    ROLLED_BACK --> [*]
```

- **The `AWAITING_*` states are derived.** A run is `AWAITING_APPROVAL` only when nothing else can make progress.
  If one parallel branch waits for a human while another is still running, the run stays `RUNNING`.
- **The three unhappy terminal states differ in cause, not in clean-up.** All of them run the compensations first:
  - `FAILED`: a stage failed for good (retries, fallback and re-plans exhausted, or a hard policy violation).
  - `HALTED`: a deliberate safe-stop.
  - `ROLLED_BACK`: a human rejected with "abort".
- If a compensation itself fails, the run keeps its terminal state but gets `cleanupRequired = true`. The run
  report lists what's left behind (branch, PR, worktree).

### Stage

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> READY: all deps SUCCEEDED or SKIPPED
    PENDING --> SKIPPED: deps done and approval not required - agent none
    READY --> RUNNING: executor slot free and budgets left
    RUNNING --> READY: attempt failed, attempts or fallback left - after backoff
    RUNNING --> SUCCEEDED: exit gates pass, no approval needed
    RUNNING --> AWAITING_APPROVAL: exit gates pass, human decision needed
    AWAITING_APPROVAL --> SUCCEEDED: approved
    RUNNING --> FAILED: attempts and fallback exhausted, hard violation, or cancelled by stop
    AWAITING_APPROVAL --> FAILED: rejected with abort, or timed out
    PENDING --> INVALIDATED: upstream changed - re-plan
    READY --> INVALIDATED: upstream changed - re-plan
    RUNNING --> INVALIDATED: upstream changed - agent cancelled
    AWAITING_APPROVAL --> INVALIDATED: rejected with feedback - re-plan
    SUCCEEDED --> INVALIDATED: upstream changed - re-plan
    SUCCEEDED --> ROLLED_BACK: compensation done
    FAILED --> ROLLED_BACK: compensation done
    READY --> FAILED: cancelled by stop before dispatch
    SKIPPED --> INVALIDATED: upstream changed - re-plan
    INVALIDATED --> [*]: next generation starts in PENDING
    SKIPPED --> [*]
    ROLLED_BACK --> [*]
```

- **One attempt** = entry gates → agent → exit gates. Any failure in that sequence fails the attempt.
- **Retry backoff:** a retried stage goes back to `READY` with a `notBefore` time.
- **Generations:** each stage execution has a **generation**. Re-planning marks the current generation
  `INVALIDATED` and creates the next one in `PENDING`, so earlier attempts, outputs and decisions are never
  overwritten.
- **`AWAITING_APPROVAL` means "waiting for a human decision" in general.** For `ambiguity-check` that decision is
  answering questions, and the run then shows `AWAITING_CLARIFICATION`.

## 5. Scheduling, concurrency and persistence

- **Readiness:** after every transition the engine recomputes the run's `READY` set. A stage is ready when all its
  `dependsOn` are `SUCCEEDED` or `SKIPPED` in their current generation, and its `notBefore` has passed.
- **Bounded parallelism:** `READY` stages are submitted to a bounded executor (`app.scheduler.max-parallel-stages`,
  default 4), shared across runs. When it's full, stages simply stay `READY`. That's backpressure, not failure.
- **Joins:** a stage with several dependencies stays `PENDING` until *all* of them are satisfied. If any branch
  `FAILED`, the join never becomes ready, and the run's failure handling takes over (§8).
- **Serialized transitions per run:**
  - Every transition runs in a transaction that takes `SELECT … FOR UPDATE` on the run row.
  - `stage_execution` carries an `@Version` for optimistic locking.
  - Agents run **outside** transactions; only their results are committed.
- **Persist-then-act:** state is persisted after **every** transition, before the next action is dispatched. The
  database is the single source of truth; nothing is kept only in memory.
- **Resume after restart:**
  - Attempts still marked `RUNNING` have no live worker, so they're closed as failed (`reason=interrupted`) and go
    through the normal retry policy.
  - `READY` stages are resubmitted; `AWAITING_*` stages keep waiting.
  - This is safe because every attempt starts from a fresh worktree at the stage's base commit, and outward
    actions are idempotent: push by branch name, find an existing PR before creating one.

## 6. Context, artifacts, decisions and lineage

**Artifacts** are the only way stages pass information on. Each is an `artifact_version`:
- `(run, key, version)`, with `content` (JSON or text) and `sha256(content)`;
- the producing stage, generation and attempt;
- `supersedes`, the previous version of the same key.

Versions are immutable. A new version never overwrites an old one.

| Key | Produced by | Consumed by |
|---|---|---|
| `requirement` | human (run creation) | intake |
| `requirement-spec` | intake | all later stages |
| `ambiguity-report`, `clarifications` | ambiguity-check, human | impact-analysis onward |
| `impact-report` | impact-analysis | design, design-approval, policy-scan |
| `design-doc`, `design-feedback` | design, human | implementation onward |
| `implementation-change-set` (commit, diff stats, patch hash) | implementation | tests, docs, policy-scan, join |
| `tests-change-set`, `docs-change-set`, `policy-report` | parallel stages | join, release-readiness |
| `merge-result`, `validation-report` | join, validation | release-readiness (and implementation, on re-plan) |
| `release-checklist`, `risk-summary`, `pull-request` | release-readiness | final-approval |

**`StageContext`** is what an agent receives:
- the run id and stage definition, and the generation and attempt;
- the **latest valid version of every artifact produced by the stage's ancestors**;
- **feedback**: the previous attempt's gate findings, rejection comments, validation failure reports;
- a handle to the stage's workspace;
- the remaining budget.

**`AgentResult`** is what it returns:
- a status: `SUCCEEDED`, `FAILED(retryable)` or `NEEDS_HUMAN`;
- the produced artifacts and decisions;
- usage: model, tokens, duration, and a prompt hash.

**Decisions** record *why*. Each decision has:
- a type, such as `HIGH_IMPACT_CLASSIFICATION`, `DESIGN_CHOICE`, `AUTO_SKIP`, `APPROVAL`, `REJECTION`, `RETRY`,
  `FALLBACK`, `REPLAN`, `ROLLBACK` or `POLICY_VIOLATION`;
- an actor: an agent, `human:<name>`, or `system`;
- a summary and rationale;
- links to the **input artifact versions** it was based on and the **output versions** it produced.

That makes lineage a graph walk: for any line in the final PR, follow `pull-request ← merge-result ← change-set ←
design-doc v2 ← design-feedback v1 (human) ← impact-report …`, with the decision and actor at every step.

```mermaid
flowchart LR
    req["requirement v1"] --> d1{{"decision: spec<br/>intake, attempt 1"}} --> spec["requirement-spec v1"]
    spec --> d2{{"decision: HIGH_IMPACT<br/>schemaMigration=true"}} --> imp["impact-report v1"]
    imp --> d3{{"decision: DESIGN_CHOICE"}} --> dd1["design-doc v1"]
    dd1 --> d4{{"REJECTION by human:alice<br/>'use a nullable column'"}} --> fb["design-feedback v1"]
    fb --> d5{{"REPLAN: design gen 2"}} --> dd2["design-doc v2<br/>supersedes v1"]
    dd2 --> d6{{"APPROVAL by human:alice"}} --> cs["change-set v1"]
```

## 7. Dynamic re-planning

A re-plan happens when an **upstream output changes after downstream stages have used, or started to use, the old
one**:

| Trigger | New artifact version | Re-plans from |
|---|---|---|
| Clarification answered | `clarifications` | ambiguity-check |
| Design rejected with feedback | `design-feedback` | design (`reworkTarget`) |
| Validation failed | `validation-report` (failure details) | implementation (`onFailure.replanFrom`) |
| Final approval rejected with feedback | `release-feedback` | implementation (`reworkTarget`) |

**Algorithm**, in one run-locked transaction:
1. **Record** the new artifact version and a `REPLAN` decision linking it to the stages it invalidates.
2. **Find affected stages:** the re-plan root plus all of its descendants in the DAG.
3. **Invalidate them** in reverse topological order:
   - cancel the agent if it's `RUNNING`;
   - run the generation's compensation if it has side effects (e.g. reset the implementation worktree, close the draft PR);
   - mark it `INVALIDATED`.
4. **Create the next generation** of each affected stage in `PENDING`.
5. **Hand back** to the scheduler. The re-plan root becomes `READY` at once, because its own dependencies are
   unchanged, and its context now includes the feedback.

Stages *outside* the affected set keep their results: a design rejection doesn't redo intake. Each re-plan counts
against `app.budgets.max-replans` (default 3). Once that's exhausted, the run fails instead of looping.

```mermaid
sequenceDiagram
    actor H as Human
    participant API
    participant E as Engine
    participant DB as Postgres
    participant S as Scheduler
    E->>DB: design-approval → AWAITING_APPROVAL (run AWAITING_APPROVAL)
    H->>API: POST …/stages/design-approval/reject {feedback, mode: replan}
    API->>E: reject
    E->>DB: lock run, save design-feedback v1, REJECTION + REPLAN decisions
    E->>DB: design gen1, design-approval gen1 → INVALIDATED; gen2 → PENDING
    E->>DB: audit events (hash-chained)
    E->>S: recompute READY → design gen2
    S->>E: design gen2 runs with feedback in StageContext
    E->>DB: design-doc v2 (supersedes v1) … design-approval gen2 → AWAITING_APPROVAL
```

## 8. Failure handling: retry, fallback, rollback

```mermaid
flowchart TD
    fail["attempt failed<br/>gate failure, agent error, timeout"] --> hard{"hard policy<br/>violation?"}
    hard -->|yes| rb
    hard -->|no| left{"attempts left?"}
    left -->|yes| backoff["wait: backoff × multiplier + jitter<br/>(retry budget)"] --> retry["retry with findings<br/>as feedback"]
    left -->|no| fb{"fallbackAgent<br/>not yet used?"}
    fb -->|yes| fallback["one attempt with<br/>fallbackAgent"]
    fb -->|no| rp{"onFailure.replanFrom<br/>and re-plans left?"}
    rp -->|yes| replan["re-plan from upstream stage (§7)"]
    rp -->|no| rb["rollback: run compensations<br/>in reverse topological order"]
    rb --> failed(["run FAILED<br/>stages ROLLED_BACK"])
```

- **Bounded retries:**
  - Per-stage `maxAttempts` with exponential backoff and jitter, plus a run-wide `max-retries` budget.
  - A retry sees the previous attempt's gate findings, e.g. "diff touched `pom.xml`, new dependency not approved".
  - Only `FAILED(retryable)` agent results and soft gate failures are retried.
- **Fallback:** one extra attempt with `fallbackAgent`. For implementation that's `claude-code-conservative`: the same
  tools with a "smallest possible diff" prompt. The switch is recorded as a `FALLBACK` decision.
- **Rollback:**
  - Compensations run **in reverse topological order** over every stage generation with side effects that started:
    close the draft PR and delete the remote branch, then reset or drop the worktrees, then delete the local branch.
  - Compensations are idempotent and audited. Each is retried up to 3 times; persistent failure sets `cleanupRequired`.
  - Artifacts, decisions and audit events are **never** deleted. Rollback undoes effects, not history.

## 9. Safe-stop: kill switch and budgets

| Trigger | Scope |
|---|---|
| `POST /api/v1/runs/{id}/stop` | one run |
| `app.safety.kill-switch=true` | all runs: new runs refused (`503`), running ones halted; checked before every dispatch |
| `max-wall-time` (default 2 h, **excluding** time waiting for humans) | one run |
| `max-agent-calls` (60), `max-retries` (10), `max-replans` (3) | one run |
| human wait timeout (approval/clarification stage `timeout`, default 7 d) | one run |

**Procedure:**
1. Stop dispatching for the run.
2. Cancel running attempts: interrupt the worker and **destroy the `claude` process tree**.
3. Cancel pending approvals.
4. Run the rollback (§8).
5. Set the run to `HALTED` with the reason.
6. Write the audit event and the final run report.

Budgets are checked **before** each dispatch and each retry, so a run never starts work it isn't allowed to finish.

## 10. Human checkpoints

| Checkpoint | When | Approve | Reject with feedback | Reject with abort |
|---|---|---|---|---|
| Clarification | `ambiguity-check` found open questions | n/a; the answer is the input (`POST …/clarifications`) | n/a | `stop` |
| `design-approval` | impact report flags schema migration, security or new dependency | implementation starts | re-plan from `design` | rollback → `ROLLED_BACK` |
| `policy-scan` approval | diff adds a dependency the impact report didn't declare | join proceeds | re-plan from `implementation` | rollback → `ROLLED_BACK` |
| `final-approval` | always | draft PR marked **ready for review** | re-plan from `implementation` | rollback (PR closed) → `ROLLED_BACK` |

- **Recording:** every decision captures the actor (`X-Actor` header; no auth in this layer), a comment, the time,
  and the artifact versions shown to the human. The approval binds to *those* versions: approving after a re-plan
  has replaced them returns `409 Conflict`.
- **Merging is never automated.** The orchestrator's GitHub token can open and update PRs but isn't used to merge,
  and there's no merge endpoint.

## 11. Policy guardrails

Guardrails are **gates**, evaluated on the stage's diff against the base commit (and against `v1.1-layer1` for
migrations). They run at the exit of every writing stage, in `policy-scan` on the whole implementation diff, after
`join`, and once more right before the branch is pushed.

| Rule | How it's checked | Violation |
|---|---|---|
| **Only `service/**` may change**, and only the stage's `writeScope` | `git diff --name-status` (renames: both paths); symlinks must not point outside `service/` | **hard:** no retry → rollback, `FAILED` |
| **Applied Flyway migrations are never edited** | any `M`/`D`/`R` of a file under `service/src/main/resources/db/migration` that exists at the base ref; new files must be `V<n>__*.sql` with `n` greater than the highest base version | **hard** |
| **No secrets in diffs** | added lines matched against patterns (private keys, cloud/GitHub/Anthropic tokens, `password=`-style assignments with high entropy); added `.env` files | **hard**; the audit stores rule and location only, never the matched value |
| **Maximum diff size** | added + deleted lines ≤ `app.policy.max-diff-lines` (1500) | **soft:** retry with "make it smaller", then fallback |
| **New dependencies need approval** | `<dependency>` set in `service/pom.xml` vs base | declared in an approved design: OK; undeclared: `policy-scan` → `AWAITING_APPROVAL` |

Agents are also constrained at the source (§12): restricted tools, no `git push`, no network beyond the model
API, and a worktree as their only working directory. The orchestrator, not the agent, commits and pushes.

## 12. Agents

```java
public interface Agent {
    AgentResult execute(StageContext context);   // must honour cancellation (thread interrupt) and the attempt timeout
}
```

| Agent | Used by | How |
|---|---|---|
| `FakeAgent` (`app.agents.provider=fake`, the default) | every engine integration test | Scripted per stage: succeed, fail N times then succeed, take time, block, ask questions, emit a violating diff, flag high impact. Deterministic, so every control path is testable. |
| `claude-code-analysis` | intake, ambiguity-check, impact-analysis, design, release-readiness | `ClaudeCodeAgent`, **analysis profile**: read-only tools (`Read`, `Grep`, `Glob`); no edits, no Bash. Working directory: a read-only checkout of the run's latest code (the merged commit, else the implementation commit, else `v1.1-layer1`). |
| `claude-code` | implementation, tests, docs | `ClaudeCodeAgent`, **code profile**: `Read`, `Grep`, `Glob`, `Edit`, `Write`, and Bash only as `./mvnw` in `service/`. Working directory: the attempt's fresh worktree (§13). The orchestrator commits the changes with `runId/stage/attempt` in the message. |
| `claude-code-conservative` | implementation fallback | Same tools as `claude-code`; the prompt adds a "smallest possible diff" section (`prompts/_conservative.md`). |
| Built-ins | policy-scan, join, validation, PR steps | Deterministic Java/git/Maven actions behind the same interface, so they get the same retries, timeouts and audit. |

### Headless Claude Code (`agent.claude.ClaudeCodeAgent`)

No Claude API and no API key: every model stage runs the Claude Code CLI, which uses its own login.

```text
claude -p --output-format json --max-turns <n> [--model <m>]
       --allowedTools <profile tools…> --disallowedTools <deny-list…>      (prompt on stdin, cwd = worktree)
```

- **Prompt:** `src/main/resources/prompts/<stage>.md`, filled from the `StageContext`: `{{requirement}}`,
  `{{artifacts}}` (every upstream artifact version, labelled `key vN`), `{{feedback}}` (earlier attempts' failure
  reasons and gate findings, human rejections, validation failure reports), `{{writeScope}}`. The profile's rules
  (`_rules-analysis.md` or `_rules-code.md`) are appended. The prompt goes to stdin (never in `ps`), and only its
  SHA-256 is stored.
- **Output contract:** every prompt asks for a final fenced ` ```json ` block with the stage's artifacts
  (`StageOutputs`), e.g. `{"impact-report": {"highImpact": {…}, "rationale": …, "declaredDependencies": […]}}`.
  The block is parsed and validated (required keys, field types, `groupId:artifactId` dependencies, risk level).
  Missing or invalid output **fails the attempt with the reasons**, which the retry receives as feedback. Only the
  schema's keys become artifacts, so an agent can't forge `merge-result` or `pull-request`.

| Stage | Artifacts in the JSON block |
|---|---|
| intake | `requirement-spec {summary, acceptanceCriteria[], interpretations[{choice, alternatives[], basis: stated\|clarified\|inferred}]}`: intake must not resolve an ambiguous requirement silently; every reading it chose is declared |
| ambiguity-check | `ambiguity-report {openQuestions[{id, text}]}`: non-empty → `NEEDS_HUMAN` (clarification pause). It checks **scope** first (the raw requirement against intake's spec: every `inferred` choice that changes what gets built becomes a question), then behaviour inside that scope |
| impact-analysis | `impact-report {highImpact{schemaMigration, security, newDependency}, rationale, declaredDependencies[]}` |
| design | `design-doc {markdown}` plus optional `decisions[{summary, rationale}]` (recorded as `DESIGN_CHOICE`) |
| implementation, tests, docs | `<stage>-report {summary}`; the code itself is the worktree diff, committed by the orchestrator |
| release-readiness | `release-checklist {items[{text, done}]}`, `risk-summary {risk: low\|medium\|high, summary}` |

- **Timeout and cancellation:** the attempt timeout (the stage's `timeout`, capped by the run's remaining wall-time
  budget) and any cancellation (stop, re-plan, kill switch) **destroy the whole process tree** (`claude` and every
  tool it spawned), then the attempt fails or is discarded.
- **Usage:** duration, model (from `modelUsage`), input tokens (including cache reads and writes), output tokens,
  `total_cost_usd` and `num_turns` from the JSON output are stored on the attempt and in its `AGENT_CALL` audit
  event, also for failed attempts.
- **Isolation:** `ANTHROPIC_API_KEY` and GitHub tokens (`GH_TOKEN`, `GITHUB_TOKEN`, …) are removed from the
  agent's environment. The deny-list (`git push`, `git remote`, `gh`, `curl`, `wget`, web tools) wins over the
  allow-list. The agent never commits or pushes.
- **Config** (`app.agents.claude.*`): `binary`, `model`, `max-turns`, `profiles.{analysis,code}-allowed-tools`,
  `profiles.disallowed-tools`, `extra-args`.

Agent credentials come from the environment and are **never** included in `StageContext`, artifacts, prompts or audit events.

## 13. Workspace: git, worktrees, PRs

`workspace.git.GitWorkspace` (`app.workspace.provider=git`) implements `Workspace` with git and `gh`. Every
outward effect goes through it; `FakeWorkspace` is the in-memory twin tests use.

- **Target:** this repository (`app.target.repo-path`), with runs branching from **`v1.1-layer1`**
  (`app.target.base-ref`). That's Layer 1 in the monorepo layout. `v1.0-layer1` predates the move into `service/`
  and isn't used.
- **Worktrees** live under `app.target.worktree-root/<runId>/`, which must be **outside** the repository (checked at
  startup); the orchestrator's own checkout is never touched.

| Worktree | Created by | At |
|---|---|---|
| `<stage>-g<gen>-a<attempt>` | every attempt of a writing stage (implementation, tests, docs) | the stage's base commit: `v1.1-layer1` for implementation, the implementation commit for tests and docs (so the parallel branches each get their own) |
| `merge-<stage>-g<gen>` | `builtin:merge` (join) | the **run branch** `sdlc/<runId8>-<slug>`, reset to the implementation commit with `worktree add -B` |
| `read-<sha>` | analysis agents | a detached, read-only checkout of the run's latest code |
| `verify-<sha>` | `builtin:mvn-verify`, only if no merge worktree is at the commit | temporary; removed afterwards |

- **Commits:** after a writing agent returns, the orchestrator runs `git add -A && git commit` in the worktree (as
  `sdlc-orchestrator`, hooks disabled) and pins the commit as `refs/sdlc/<runId>/<stage>-g<gen>-a<attempt>`.
- **Diffs for policies come from git:** `git diff --raw -M` (change types, renames, symlink modes) plus a
  zero-context patch (added lines with their new line numbers, deleted-line counts) of `base..HEAD`. So every §11
  policy, the `policy-scan` and the pre-push check run on the real change set. Applied migrations are listed with
  `git ls-tree` at `v1.1-layer1`.
- **`builtin:compiles`:** `./mvnw -B -q compile` in `service/` of the attempt's worktree (`compile-timeout`).
- **Join (`builtin:merge`):** merges the parallel stages' commits into the run branch in the fixed `dependsOn` order
  (tests, then docs) with `git merge --no-ff`. A conflict aborts the merge and fails the join with the conflicting
  paths.
- **Validation (`builtin:mvn-verify`):** `./mvnw -B verify` in `service/` of the merged worktree, with Testcontainers
  (needs Docker), under `verify-timeout`; the process tree is killed on timeout or cancel. The `[ERROR]` lines (or the
  log's tail) become the `validation-report` failures, which the re-plan feeds back to implementation.
- **Release (`builtin:open-draft-pr`):** after the pre-push policy check, the **orchestrator** pushes the merged
  commit to the run branch (`git push --force <remote> <sha>:refs/heads/<branch>`; the branch is the run's alone and
  re-plans rewrite it) and opens a **draft** PR to `main` with `gh pr create --draft`, or reuses the open one for the
  branch. Title: the requirement's first line. Body: requirement, release checklist, risk summary and high-impact
  flags, a lineage table (artifact versions, producers, hashes), the base and head commits, a link to the run report
  (`app.workspace.github.run-report-url`), and the audit head hash. Agents never push. Branch names outside
  `app.target.branch-prefix` (and `main`) are refused.
- **Final approval** runs `gh pr ready`. Nothing merges; that stays human.
- **Compensations** (idempotent; found by name, so a repeat is a no-op):
  - `reset-worktree` / `drop-worktree`: remove the generation's attempt worktrees and pinned refs; for the join,
    its merge worktree and the local run branch.
  - `close-pr-and-delete-branch`: `gh pr close` every open PR of the run's branches, delete the remote branches
    (`git push --delete`), then the local ones.
- **Config** (`app.workspace.git.*`, `app.workspace.github.*`): git binary, remote, author, git/compile/verify
  timeouts and Maven arguments; `gh` binary, PR base branch, `gh` timeout, run-report URL. `gh` authenticates with
  its own login or `GH_TOKEN` from the environment.

## 14. Audit trail

`audit_event` is **append-only** and **hash-chained per run**:

```text
hash(n) = SHA-256( hash(n-1) ‖ canonical-json{ runId, seq, occurredAt, actor, type, stageId, generation, attempt, payload } )
hash(0) = 64 × "0"
```

- **What's recorded:** every run and stage transition, gate result, agent call (agent, model, prompt hash, tokens,
  duration, outcome), artifact version, decision, approval or rejection, policy finding (redacted), compensation,
  budget breach and stop.
- **Append-only:** the application has no update or delete path, a database trigger rejects `UPDATE`/`DELETE`, and
  the app's database role is meant to get `INSERT`/`SELECT` only.
- **Truncation:** a chain alone can't detect events deleted from its **end**. So `workflow_run` stores the
  **head hash and event count**, updated in the same transaction as each append. The head hash is also written to
  the run report and the PR description.
- **`GET /api/v1/runs/{id}/audit/verify`** recomputes the chain and returns `{valid, events, headHash,
  firstInvalidSeq}`.

## 15. Metrics

**Micrometer meters**, available at `/actuator/metrics`:

| Meter | Tags |
|---|---|
| `sdlc.runs.started`, `sdlc.runs.completed` | `outcome` = succeeded, failed, halted or rolled_back |
| `sdlc.run.duration` | `outcome` |
| `sdlc.stage.duration` | `stage`, `outcome` |
| `sdlc.stage.retries`, `sdlc.stage.fallbacks`, `sdlc.replans`, `sdlc.rollbacks` | `stage` |
| `sdlc.agent.calls`, `sdlc.agent.tokens` | `agent` |
| `sdlc.human.wait` | `checkpoint` |

**`GET /api/v1/metrics/summary?since=30d`** is computed from persisted data, so it survives restarts:

| Field | Definition |
|---|---|
| `successRate` | `SUCCEEDED` runs / terminal runs. |
| `retriesPerRun`, `fallbacksPerRun`, `replansPerRun` | Averages over terminal runs. |
| `rollbackFrequency` | Runs with at least one compensation / terminal runs. Also the total compensations. |
| `mttr` | Mean time from a stage attempt **failing** to the **next success of the same stage** in the same run. Episodes that never recovered are counted separately (`unrecoveredFailures`). |
| `endToEndLatency` | p50 / p95 / max from creation to terminal state; reported **with and without** human wait time. |
| `stageLatency` | p50 / p95 per stage id over successful attempts. |
| `runsByOutcome` | Counts per terminal state. |

## 16. Human interface: dashboard, API, CLI, run report

Humans work through a **web dashboard**, a REST API, a small CLI that wraps the API, and a Markdown report per run.
The dashboard and the CLI are both plain clients of the API: neither has a back door into the engine.

| Method and path | Purpose |
|---|---|
| `GET /api/v1/runs` | List runs, newest first: `id`, `requirement`, `state`, `createdAt`, `finishedAt`, `cleanupRequired`. A bare array or a Spring `Page` (`content`). |
| `POST /api/v1/runs` | Start a run: `{requirement}` → `201` with run id. `503` while the kill switch is on. |
| `GET /api/v1/runs/{id}` | Run state, every stage (state, generation, attempts), pending checkpoint, budgets used. |
| `GET /api/v1/runs/{id}/audit` | Audit events in order. |
| `GET /api/v1/runs/{id}/audit/verify` | Verify the hash chain (§14). |
| `POST /api/v1/runs/{id}/stages/{stageId}/approve` | `{comment}`. `409` if the stage isn't awaiting approval or its inputs changed. |
| `POST /api/v1/runs/{id}/stages/{stageId}/reject` | `{feedback, mode: replan \| abort}`. |
| `POST /api/v1/runs/{id}/clarifications` | `{answers}` → new `clarifications` version → re-plan. |
| `POST /api/v1/runs/{id}/stop` | Safe-stop the run (§9). |
| `GET /api/v1/metrics/summary?since=24h` | §15. `since` is `24h`, `7d`, `30d` (default), `90d` or ISO-8601; runs created in the window. |
| `GET /api/v1/runs/{id}/report` | The Markdown run report (`text/markdown`). |
| `GET`/`POST /api/v1/kill-switch` | Read or set `{engaged}` at runtime (starts from `app.safety.kill-switch`). |

`POST /runs` also accepts optional per-run `budgets` (`maxWallTime` ISO-8601, `maxAgentCalls`, `maxRetries`,
`maxReplans`) that can only lower the configured ones. `approve` also accepts optional `generation` and
`artifactVersionIds` for strict binding: `409` if they differ from what is awaiting. Without them, the approval
binds to the versions recorded when the checkpoint opened and is `409` if any has been superseded.

Errors are RFC 7807 `ProblemDetail`. Every `POST` takes the actor from the `X-Actor` header (§10). The **CLI**
(`orchestrator/scripts/sdlc`, bash + curl, jq only for pretty-printing) maps one command to each call and sends
`X-Actor: $USER` (override with `SDLC_ACTOR`; the URL with `SDLC_URL`):

```bash
scripts/sdlc start "Links should be able to expire"
scripts/sdlc status <runId>                              # or no id: all runs
scripts/sdlc answer <runId> q1="410 Gone"                # clarifications
scripts/sdlc approve <runId> design-approval --comment "ok"
scripts/sdlc reject <runId> final-approval --feedback "use a nullable column" [--abort]
scripts/sdlc stop <runId> [--reason …]
scripts/sdlc audit <runId> [--verify]
scripts/sdlc metrics [--since 7d]
scripts/sdlc report <runId>
```

A `4xx`/`5xx` prints the `ProblemDetail` to stderr and exits 1.

**Response fields the dashboard reads.** Field names follow §14, §15 and §17 in camelCase:
- **Run** (`GET …/runs/{id}`): `id`, `requirement`, `state`, `workflowName`, `workflowVersion`, `baseRef`, `branch`,
  `createdAt`, `finishedAt`, `cleanupRequired`, `auditHeadHash`, `auditEventCount`.
  - `budgets`: `{agentCalls|retries|replans|wallTime: {used, max}}`.
  - `stages[]`: `{stageId, dependsOn, state, generation, notBefore, attempts[]}`. `attempts[]` is
    `{attempt, agent, fallback, outcome, failureReason, startedAt, finishedAt}`. Earlier (`INVALIDATED`)
    generations may be included; the dashboard draws the latest generation of each stage. Without `dependsOn`,
    it falls back to the edges in `workflows/sdlc.yml`.
  - `pendingCheckpoint`: `null`, or `{type: APPROVAL | CLARIFICATION, stageId, generation, since, summary,
    reworkTarget, artifacts[]: {key, version, sha256, content?}, questions[]: {id, text}}`. A list
    (`pendingCheckpoints`) is also accepted. Without it, the dashboard derives approvals from stages in
    `AWAITING_APPROVAL`.
- **Clarification answers** are sent as `{answers: {<questionId>: "text"}}`.
- **Audit event:** `{seq, occurredAt, actor, type, stageId, generation, attempt, payload, hash}`.
- **Durations** are ISO-8601 strings (`PT1M30S`) or numbers of seconds. A field whose name ends in `Ms` is in
  milliseconds.

**Web dashboard.** Spring Boot serves it from `src/main/resources/static/` at `http://localhost:8081/`. It's plain
HTML, CSS and ES-module JavaScript: no build step and no framework. Its only outside dependency is Mermaid, loaded
from `cdn.jsdelivr.net`. Without network access the DAG falls back to a built-in layered layout.

| Page | Shows | Calls |
|---|---|---|
| `#/runs` | Runs with their status; a form to start a run; open a run by id | `GET /runs` (every 5 s), `POST /runs` |
| `#/runs/{id}` | Requirement, status, branch, PR and budgets; the **DAG as Mermaid, coloured by stage state**; the stage table (generation, attempts, duration, agent); the pending checkpoint panel; the audit trail | `GET /runs/{id}` **every 2 s** until the run is terminal; `GET …/audit` when the event count changes |
| ↳ approval panel | Stage and generation, the artifact versions under review, and the **Approve** and **Reject with feedback** forms (re-plan from the rework target, or abort) | `POST …/approve`, `POST …/reject` |
| ↳ clarification panel | One **Answer** field per open question | `POST …/clarifications` |
| ↳ **Stop** | Safe-stop, after a confirmation | `POST …/stop` |
| ↳ **Verify chain** | Valid or invalid, event count, head hash. Highlights `firstInvalidSeq` and warns if the head hash differs from the run's stored anchor (truncation). | `GET …/audit/verify` |
| `#/metrics` | §15 summary over 24 h, 7 d, 30 d or 90 d: tiles, runs by outcome, end-to-end latency with and without human wait, per-stage p50/p95 | `GET /metrics/summary?since=…` |

- **Errors.** Every `ProblemDetail` is shown, never swallowed: status, title, detail, `type`, `instance` and any
  extension members.
  - Form errors appear next to the form.
  - Polling and load errors appear in a dismissible banner, de-duplicated so a failing poll shows once.
  - A `409` on approve, reject or answer means the checkpoint changed (a re-plan replaced the artifacts shown, or
    someone else decided). The dashboard reports it and reloads the run, and the human decides again on the
    current versions.
- **Actor.** The "Acting as" name is kept in `localStorage` and sent as `X-Actor` on every `POST`. There's no
  authentication in this layer (§10).
- **No merge.** The dashboard has no merge control, because the API has no merge endpoint.
- **Polling does no harm.** Forms aren't re-rendered while the checkpoint is unchanged, so a half-typed comment
  survives the 2 s refresh. Polling pauses while the tab is hidden.
- **Safe rendering.** Server text is inserted as text nodes, never as HTML. Mermaid runs with
  `securityLevel: 'strict'`, and node labels are entity-escaped.
- **Without `GET /api/v1/runs`.** If the list endpoint returns `404`/`405`, the runs page shows the runs opened from
  this browser, each fetched individually, with their status.

**Run report:** `orchestrator/runs/<runId>.md` is git-ignored. It's regenerated after every transition, written to
a temp file and atomically renamed. It contains:
- the requirement and current status;
- a **Mermaid DAG coloured by stage state**;
- stage table: generations, attempts, durations, agents;
- **decisions with lineage**;
- approvals and clarifications;
- policy findings, redacted;
- the full audit trail with hash prefixes and the head hash;
- the run's metrics;
- what's left to clean up, if anything.

## 17. Data model

The schema is `V1__engine_schema.sql`, plus `V2__attempt_usage_cost.sql` (cost, duration and turns of each Claude
Code call):

```mermaid
erDiagram
    workflow_run ||--o{ stage_execution : has
    stage_execution ||--o{ stage_attempt : has
    workflow_run ||--o{ artifact_version : has
    workflow_run ||--o{ decision : has
    decision ||--o{ decision_artifact : links
    artifact_version ||--o{ decision_artifact : "input or output"
    workflow_run ||--o{ human_action : has
    workflow_run ||--o{ audit_event : has

    workflow_run {
        uuid id PK
        text requirement
        text workflow_name
        int workflow_version
        text state
        text base_ref
        text branch
        int replans_used
        int retries_used
        int agent_calls_used
        bool cleanup_required
        char audit_head_hash
        int audit_event_count
        timestamptz created_at
        timestamptz finished_at
    }
    stage_execution {
        bigint id PK
        uuid run_id FK
        text stage_id
        int generation
        text state
        timestamptz not_before
        int version
    }
    stage_attempt {
        bigint id PK
        bigint stage_execution_id FK
        int attempt
        text agent
        bool fallback
        text outcome
        text failure_reason
        text model
        bigint input_tokens
        bigint output_tokens
        float cost_usd
        bigint agent_duration_ms
        int num_turns
        timestamptz started_at
        timestamptz finished_at
    }
    artifact_version {
        bigint id PK
        uuid run_id FK
        text key
        int version
        char sha256
        jsonb content
        bigint produced_by_attempt FK
        bigint supersedes FK
    }
    decision {
        bigint id PK
        uuid run_id FK
        text type
        text actor
        text summary
        text rationale
    }
    decision_artifact {
        bigint decision_id FK
        bigint artifact_version_id FK
        text role
    }
    human_action {
        bigint id PK
        uuid run_id FK
        text stage_id
        text action
        text actor
        text comment
    }
    audit_event {
        bigint id PK
        uuid run_id FK
        int seq
        text type
        text actor
        jsonb payload
        char prev_hash
        char hash
    }
```

Constraints:
- `UNIQUE(run_id, stage_id, generation)`;
- `UNIQUE(run_id, key, version)`;
- `UNIQUE(run_id, seq)` on `audit_event`;
- a partial unique index so a stage has **one** non-invalidated generation;
- `CHECK` constraints on the state enums.

## 18. Code structure

Packages are organised by feature, like `service/`. Each package's `package-info.java` states what it owns and
what it may depend on.

```text
com.jyothi.orchestrator
├── workflow/   YAML definition, startup validation (DAG, gates, agents)          → common
├── run/        engine: state machines, scheduler, re-plan, retry/fallback/rollback, safe-stop, run API
│                                       → workflow, agent, gate, artifact, workspace, audit, common
├── agent/      Agent, StageContext, AgentResult; headless Claude Code, built-ins → workflow, artifact, workspace, common
├── gate/       entry/exit gate framework                                           → artifact, workspace, workflow, common
├── policy/     guardrails as gates                                                 → gate, workspace, common
├── artifact/   versioned artifacts, decisions, lineage                             → common
├── approval/   approve / reject / clarify / stop API                               → run, artifact, audit, common
├── workspace/  git worktrees, merge, push, draft PR, compensations                  → common
├── audit/      hash-chained audit log, verify API                                  → common
├── metrics/    Micrometer meters, summary API (listens to engine events)           → run, audit, common
├── report/     Markdown run report (listens to engine events)                      → run, artifact, audit, metrics, common
└── common/     ProblemDetail errors, app.* config records, clock, ids              → (nothing)
```

`run/` never depends on `approval/`, `metrics/` or `report/`. It publishes events, and those packages call in or
listen, so the dependency graph has no cycles.

## 19. Testing strategy

- **Unit:** workflow validation (cycles, unknown dependencies), stage and run transition tables, backoff and
  budget arithmetic, each policy rule on fixture diffs, hash-chain computation, re-plan affected-set calculation.
- **Integration (Testcontainers Postgres, FakeAgents, a throwaway git repository with a `service/` tree):** one
  scenario per requirement:

| Scenario | Proves |
|---|---|
| happy path, low impact | DAG order, design-approval `SKIPPED`, final approval, PR step |
| parallel stages | tests/docs/policy-scan overlap in time; join waits for the slowest |
| retry then success; fallback succeeds | bounded retries with backoff, `FALLBACK` decision |
| everything fails | reverse-order compensations, run `FAILED`, stages `ROLLED_BACK` |
| clarification; design rejected | `AWAITING_*`, re-plan, generations, superseded artifacts, lineage |
| validation fails once | re-plan from implementation, `max-replans` respected |
| stop mid-run; budget exceeded; kill switch | `HALTED`, running agent cancelled, rollback |
| path outside `service/`; migration edit; secret; undeclared dependency | hard fail without retry; approval for the dependency |
| tamper with an audit row (as superuser); delete the last event | `verify` reports the first invalid seq; head-hash mismatch |
| restart mid-run | resume from persisted state |
| metrics summary | success rate, MTTR, latencies from known scenarios |

- **Real implementations, deterministically (no real Claude, no network):**

| Test | Proves |
|---|---|
| `ClaudeCodeAgentTest` (stub `claude` script) | command line and per-profile tools, prompt on stdin with context and feedback, JSON parsing and schema validation, clear failure reasons for missing/invalid output, usage and cost recorded, clarification pause, timeout and cancellation kill the whole process tree |
| `GitWorkspaceIT` (temp repo, local bare remote, stub `mvnw` and `gh`) | worktrees from the tag outside the repo, parallel worktrees + ordered merge on the run branch, conflict detected, diffs from git (line numbers, renames, deletions, symlinks), compile/verify with captured failures, one draft PR (idempotent), `gh pr ready`, refusal of non-run branches, idempotent rollback (PR closed, branches and worktrees gone) |
| `GitDiffPoliciesIT` | every §11 policy on a real git diff |
| `RealAgentsEndToEndIT` | Spring context with `claude-code` + `git`: requirement → draft PR on the bare remote with only `service/**` changed, then ready for review; reject-abort closes the PR and deletes the branch |
| `SdlcCliTest` | every CLI command against a stub HTTP server |

- **End-to-end with real Claude Code (manual):** a real requirement against `service/`, ending in a draft PR; see
  the README's "Run for real".

## 20. Design decisions and alternatives

| Decision | Alternatives | Why |
|---|---|---|
| Build the engine (DAG, state machines, scheduler) | Temporal, Camunda, Airflow, LangGraph | Orchestration is what's being assessed, so it should be visible and testable in this codebase. Postgres-persisted state gives the resumability and audit those tools provide, without hiding the logic. |
| Workflow in validated YAML | Java DSL, BPMN | Declarative and diff-able. Validated at startup, so a broken graph never runs. |
| Postgres for state, artifacts and audit | Event store, files | Transactions give atomic transitions and appends, and it's the same stack as `service/`. |
| In-process bounded executor | Message queue and workers | One instance is enough here. Persist-then-act makes a later move to workers straightforward. |
| Worktree per writing stage | One shared checkout | Parallel agents can't trample each other, and every attempt starts clean, so retry and resume are safe. |
| Per-run hash chain plus head anchor | Global chain; no chain | Verification is per run, and runs don't serialize on one chain. The anchor catches truncation. |
| Re-plan by invalidation and generations | Restart the run; mutate in place | Redoes only what changed and keeps full history for lineage. |
| Static web dashboard (plain HTML/JS in `static/`) over the REST API, plus CLI and Markdown report | No UI (REST + CLI only); a SPA framework with a build step; server-side templates | Humans need to see the DAG and decide at checkpoints. A live view of state, approvals and the audit chain makes that faster and less error-prone than curl. Kept as static files with no build step or framework so it adds no tooling to the module. It's a pure API client, so the engine and its tests don't depend on it. The Markdown report stays as the reviewable, PR-attachable record. |
| Humans approve; merging stays human | Auto-merge on green | High-impact, outward-facing actions stay under human control. |
