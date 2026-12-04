# URL Shortener + Agentic SDLC Orchestrator

[![CI](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml)

> **Reviewers, start here:** [docs/ENGINEERING_SUMMARY.md](docs/ENGINEERING_SUMMARY.md) (plan, how each requirement
> is met, validation, risks, assumptions, limitations, setup) and [docs/SCENARIOS.md](docs/SCENARIOS.md) (the
> greenfield, brownfield and ambiguous runs, with evidence).

A take-home assignment in two layers, kept in one repository:

| Layer | Directory | What it is | Status |
|---|---|---|---|
| **1** | [`service/`](service/) | A URL shortener with click analytics (Spring Boot 3.5, Java 21, PostgreSQL, Redis). It's a small, conventional, well-tested codebase built to be changed by an agent. | Done |
| **2** | [`orchestrator/`](orchestrator/) | An agentic SDLC orchestrator that makes **brownfield changes** to `service/`, such as adding custom aliases or link expiry. It drives a requirement through a DAG of SDLC stages, with human approvals, and ends in a draft pull request. | Implemented: headless Claude Code agents, git worktrees, draft PRs |

## Repository layout

```text
.
├── service/                  Layer 1: the URL shortener (self-contained Maven project)
│   ├── src/                  application code (link/, analytics/, common/) and tests
│   ├── docs/DECISIONS.md     design decisions, alternatives, limitations
│   ├── scripts/              smoke-test.sh
│   ├── Dockerfile, docker-compose.yml, .env.example
│   ├── pom.xml, mvnw
│   ├── README.md             how to run, API, configuration, testing
│   ├── REQUIREMENTS.md       requirements, assumptions, open questions
│   └── CLAUDE.md             conventions for agents working in service/
├── orchestrator/             Layer 2: the SDLC orchestrator (self-contained Maven project)
│   ├── src/                  engine packages (workflow/, run/, agent/, gate/, policy/, artifact/, …) and tests
│   ├── src/main/resources/workflows/sdlc.yml   the SDLC DAG
│   ├── docs/ARCHITECTURE.md  design: DAG, state machines, controls, audit, metrics
│   ├── docker-compose.yml    Postgres on port 5433
│   ├── pom.xml, mvnw
│   ├── README.md             how to run and test
│   ├── REQUIREMENTS.md       assignment requirements → how they're met
│   └── CLAUDE.md             conventions for working in orchestrator/
├── .github/workflows/ci.yml  CI: one job per module (service, orchestrator)
├── CLAUDE.md                 repo-level rules for agents
└── README.md                 this file
```

## Layer 1: the service

```bash
cd service
echo "IP_HASH_SECRET=$(openssl rand -hex 32)" > .env
docker compose up --build        # http://localhost:8080, Swagger UI at /swagger-ui.html
scripts/smoke-test.sh            # in another terminal
```

- [service/README.md](service/README.md): architecture, quick start, API examples, configuration, testing.
- [service/docs/DECISIONS.md](service/docs/DECISIONS.md): why it's built this way, and its limitations.
- [service/REQUIREMENTS.md](service/REQUIREMENTS.md): scope, assumptions, open questions.

## Layer 2: the orchestrator

Every model stage runs headless Claude Code (`claude -p`, no API key); the orchestrator works in git worktrees and
opens draft PRs with `gh` (how to run it for real: [orchestrator/README.md](orchestrator/README.md)). It takes a plain-English requirement, runs it
through intake, ambiguity check, impact analysis, design, implementation, parallel tests/docs/policy scan,
validation and release readiness, and opens a **draft** PR from the baseline tag `v1.1-layer1`. Humans approve
high-impact designs and the final result; merging stays human. Agents it runs may modify only `service/**`
(see [CLAUDE.md](CLAUDE.md)).

- [orchestrator/README.md](orchestrator/README.md): how to run and test.
- [orchestrator/docs/ARCHITECTURE.md](orchestrator/docs/ARCHITECTURE.md): the design, with diagrams.
- [orchestrator/REQUIREMENTS.md](orchestrator/REQUIREMENTS.md): requirements and how they're met.

## CI

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs on every push and pull request to `main`, with one
job per module, in parallel: `service` and `orchestrator` each run `./mvnw verify` in their own directory, using
Testcontainers for real PostgreSQL (and Redis for the service).
