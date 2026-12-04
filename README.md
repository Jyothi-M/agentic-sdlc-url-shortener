# URL Shortener + Agentic SDLC Orchestrator

[![CI](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml)

A take-home assignment in two layers, kept in one repository:

| Layer | Directory | What it is | Status |
|---|---|---|---|
| **1** | [`service/`](service/) | A URL shortener with click analytics (Spring Boot 3.5, Java 21, PostgreSQL, Redis). It's a small, conventional, well-tested codebase built to be changed by an agent. | Done |
| **2** | `orchestrator/` | An agentic SDLC orchestrator that makes **brownfield changes** to `service/`, such as adding custom aliases or link expiry: plan, implement, test, open a pull request. | Planned |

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
├── orchestrator/             Layer 2 (coming)
├── .github/workflows/ci.yml  CI: one job per module (currently: service)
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

Not built yet. It will live in `orchestrator/`, with its own README, and get its own CI job. It will
change `service/` only through pull requests that must pass the service's CI.
Agents it runs may modify only `service/**` (see [CLAUDE.md](CLAUDE.md)).

## CI

[`.github/workflows/ci.yml`](.github/workflows/ci.yml) runs on every push and pull request to `main`, with one
job per module. Today the `service` job runs `./mvnw verify` in `service/`, using Testcontainers for real
PostgreSQL and Redis.
