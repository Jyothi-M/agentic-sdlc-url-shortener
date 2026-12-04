# SDLC orchestrator (Layer 2)

An agentic SDLC orchestrator. It takes a plain-English requirement and drives it through a DAG of SDLC stages, ending
in a **draft pull request that changes only `service/**`**. Agents do the work; humans approve at checkpoints and
merge.

> **Status:** the engine core runs end to end with scripted fake agents and an in-memory workspace. Real headless
> Claude Code agents and real git/GitHub come next.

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

## Test

```bash
./mvnw verify                 # unit tests + Testcontainers integration tests (needs Docker)
```

CI runs the same command in the `orchestrator` job of [`../.github/workflows/ci.yml`](../.github/workflows/ci.yml).
