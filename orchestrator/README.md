# SDLC orchestrator (Layer 2)

An agentic SDLC orchestrator. It takes a plain-English requirement and drives it through a DAG of SDLC stages, ending
in a **draft pull request that changes only `service/**`**. Agents do the work; humans approve at checkpoints and
merge.

> **Status:** runs end to end with real headless Claude Code agents (`claude -p`) and a real git workspace that
> opens draft PRs with `gh`. By default it uses scripted fake agents and an in-memory workspace, so it starts with
> nothing but Java and Docker.

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the design, with diagrams of the DAG and state machines.
- [REQUIREMENTS.md](REQUIREMENTS.md): each assignment requirement and how it's met.
- [CLAUDE.md](CLAUDE.md): conventions for working in this module.
- [src/main/resources/workflows/sdlc.yml](src/main/resources/workflows/sdlc.yml): the workflow DAG.

## Run locally

Requires Java 21 and Docker. Commands run from `orchestrator/`.

```bash
docker compose up -d          # Postgres on localhost:5433 (service/ uses 5432)
./mvnw spring-boot:run        # http://localhost:8081, health at /actuator/health, Swagger UI at /swagger-ui.html
```

The web dashboard is at <http://localhost:8081/>. It covers runs, the live DAG, approvals, the audit trail and
metrics; see [docs/ARCHITECTURE.md §16](docs/ARCHITECTURE.md#16-human-interface-dashboard-api-cli-run-report).

## Run for real: headless Claude Code and draft PRs

Every model stage runs the **Claude Code CLI headless** (`claude -p`), with no Claude API key: it uses the CLI's own
login. The orchestrator works in git worktrees outside this checkout, pushes an `sdlc/<runId>-<slug>` branch and opens
a **draft** PR to `main`. Merging stays human.

Prerequisites:

| Tool | Why | Check |
|---|---|---|
| Java 21, Docker | the orchestrator and its Postgres; validation runs `service/`'s Testcontainers tests | `docker info` |
| [Claude Code](https://docs.claude.com/en/docs/claude-code) CLI, **logged in** | every model stage | `claude -p "say ok"` |
| GitHub CLI, **authenticated** for this repository | push target and draft PR | `gh auth status` |
| The baseline tag | runs branch from it | `git rev-parse v1.1-layer1` |

```bash
docker compose up -d
AGENTS_PROVIDER=claude-code WORKSPACE_PROVIDER=git ./mvnw spring-boot:run
# optional: CLAUDE_MODEL=<model>  CLAUDE_BINARY=/path/to/claude  WORKTREE_ROOT=/path/outside/the/repo
```

Then drive a run from the dashboard (<http://localhost:8081/>) or the CLI, which sends `X-Actor: $USER`:

```bash
scripts/sdlc start "Links should be able to expire after a configurable number of days"
scripts/sdlc status <runId>                         # stages, pending checkpoint, budgets
scripts/sdlc answer <runId> q1="410 Gone"           # if ambiguity-check asked questions
scripts/sdlc approve <runId> design-approval        # only for high-impact changes
scripts/sdlc approve <runId> final-approval         # marks the draft PR ready for review
scripts/sdlc reject <runId> final-approval --feedback "…" [--abort]
scripts/sdlc stop <runId>                           # safe-stop: kill agents, roll back
scripts/sdlc audit <runId> --verify
scripts/sdlc report <runId> > run.md
```

Agents get only restricted tools (read-only for analysis; edits plus `./mvnw` in `service/` for code), never `git
push` or `gh`, and no `ANTHROPIC_API_KEY` or GitHub token in their environment. Policy gates check every diff (only
`service/**`, no applied-migration edits, no secrets, size, new dependencies) before anything is pushed. Settings are
under `app.agents.claude.*` and `app.workspace.{git,github}.*` in
[`application.yml`](src/main/resources/application.yml); see
[docs/ARCHITECTURE.md §12–13](docs/ARCHITECTURE.md#12-agents).

## Test

```bash
./mvnw verify                 # unit tests + Testcontainers integration tests (needs Docker)
```

Tests never call real Claude Code or GitHub: the engine tests use scripted fakes, and the real agents and git
workspace run against stub `claude`, `mvnw` and `gh` scripts, a throwaway repository and a local bare remote.

CI runs the same command in the `orchestrator` job of [`../.github/workflows/ci.yml`](../.github/workflows/ci.yml).
