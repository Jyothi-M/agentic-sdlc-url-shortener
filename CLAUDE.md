# CLAUDE.md

Repository-level guidance for Claude Code and any other agent. This is a monorepo:

| Path | Contents | Guidance |
|---|---|---|
| `service/` | Layer 1: URL shortener (Spring Boot, Maven) | **Read `service/CLAUDE.md`** before changing anything there |
| `orchestrator/` | Layer 2: agentic SDLC orchestrator (Spring Boot, Maven; design + scaffold) | **Read `orchestrator/CLAUDE.md`** before changing anything there |
| `.github/workflows/ci.yml` | CI, one job per module (`service`, `orchestrator`) | |

## Rules

- **Agents run by the orchestrator may only modify files under `service/**`.** They must not touch
  `orchestrator/`, `.github/`, or root files (`README.md`, `CLAUDE.md`, `.gitignore`).
  A change that needs any of those goes back to a human.
- Each module is self-contained: run its commands from its own directory (e.g. `cd service && ./mvnw verify`).
  Module docs use paths relative to the module.
- Never commit secrets. `.env` files are git-ignored everywhere; commit `.env.example` instead.
- Keep CI green: a change to `service/` is done only when `cd service && ./mvnw verify` passes.
