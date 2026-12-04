# URL Shortener

[![CI](https://github.com/Jyothi-M/url-shortener/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Jyothi-M/url-shortener/actions/workflows/ci.yml)

A URL shortener with click analytics, built with Spring Boot 3, Java 21, PostgreSQL, and Redis.

## Run locally

Requires Java 21 and Docker.

```bash
docker compose up -d     # Postgres + Redis
./mvnw spring-boot:run   # http://localhost:8080 (uses the `local` profile)
./mvnw verify            # unit + integration tests (Testcontainers)
```

API docs: http://localhost:8080/swagger-ui.html

Outside the `local` and `test` profiles, set the `IP_HASH_SECRET` environment variable: the app
refuses to start with the development default.

See [REQUIREMENTS.md](REQUIREMENTS.md) for scope and [CLAUDE.md](CLAUDE.md) for architecture and key decisions.
