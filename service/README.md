# URL Shortener

[![CI](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/actions/workflows/ci.yml)

A URL shortener with click analytics, built with Spring Boot 3.5, Java 21, PostgreSQL 16 and Redis 7.

- **Shorten:** `POST /api/v1/links` returns a random 7-character code such as `Ab3dE9x`.
- **Redirect:** `GET /{code}` returns a `302` to the long URL. Lookups are cached in Redis.
- **Expiry:** links can carry an optional `expiresAt`; once it passes, the redirect returns `410 Gone`.
- **Analytics:** every redirect records a click (hashed IP, user agent, referrer) in the background. `GET /api/v1/links/{code}/stats` reports totals, unique visitors and clicks per day.
- **Protection:** link creation is rate-limited per client IP. A Redis outage slows redirects but never breaks them.

Why things are built this way, and what the known limitations are: **[docs/DECISIONS.md](docs/DECISIONS.md)**.
Scope, assumptions and open questions: [REQUIREMENTS.md](REQUIREMENTS.md). Conventions for contributors and coding agents: [CLAUDE.md](CLAUDE.md).

This is the `service/` module (Layer 1) of a monorepo; see the [repository README](../README.md) for the overall layout.
The quick start begins at the repository root; all other commands run from `service/`.

## Architecture

```mermaid
flowchart LR
    client([Client / browser])

    subgraph app["Spring Boot app"]
        rl["RateLimitInterceptor<br/>(POST /api/v1/links only)"]
        links["LinkController<br/>create, details"]
        redirect["RedirectController<br/>GET /{code} → 302 (410 if expired)"]
        stats["ClickStatsController<br/>stats"]
        lookup["LinkLookup<br/>@Cacheable"]
        publisher["ClickPublisher<br/>hashes IP (HMAC)"]
        listener["ClickEventListener<br/>@Async"]
    end

    redis[("Redis<br/>link:v2:&lt;code&gt; → JSON")]
    pg[("PostgreSQL<br/>url_mapping, click_event")]

    client -- "POST /api/v1/links" --> rl --> links --> pg
    client -- "GET /{code}" --> redirect --> lookup
    lookup -- "1. cache hit" --> redis
    lookup -. "2. miss or Redis down" .-> pg
    client -- "GET …/stats" --> stats --> pg

    redirect -- "LinkClickedEvent<br/>(after the 302 is decided)" --> publisher
    publisher -. "async, bounded queue" .-> listener
    listener -- "INSERT click_event" --> pg
```

- **Hot path:** a redirect checks Redis first. On a miss it reads Postgres and caches the result for 24 h (less if the link expires sooner). Unknown codes are never cached. Expiry is re-checked on every lookup, cached or not, so an expired link returns `410` and records no click.
- **Async click path:** a redirect publishes an in-process event carrying the already hashed IP. An `@Async` listener saves it, and failures there are logged and dropped. The redirect never waits for analytics and can't be failed by it.
- **Packages** are organised by feature: `link/` (create, resolve, redirect), `analytics/` (clicks, stats) and `common/` (errors, rate limiting, caching, IP hashing, config). `link/` never depends on `analytics/`, and `common/` depends on neither.

## Quick start

### Everything in Docker

Requires Docker (Compose v2).

```bash
cd service
echo "IP_HASH_SECRET=$(openssl rand -hex 32)" > .env   # once; .env is git-ignored (see .env.example)
docker compose up --build                             # app on http://localhost:8080
scripts/smoke-test.sh                                  # in another terminal: create, redirect, stats
```

The app starts after Postgres and Redis report healthy. It refuses to start if `IP_HASH_SECRET` is
empty or the development default.

### Local development

Requires Java 21 and Docker.

```bash
cd service
docker compose up -d postgres redis   # dependencies only
./mvnw spring-boot:run                # http://localhost:8080, "local" profile (dev IP-hash secret allowed)
```

API docs: [Swagger UI](http://localhost:8080/swagger-ui.html) · [OpenAPI JSON](http://localhost:8080/v3/api-docs) ·
Health: [`/actuator/health`](http://localhost:8080/actuator/health), `/actuator/health/liveness`, `/actuator/health/readiness`

## API examples

```bash
# Create a short link -> 201 Created
curl -i -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/some/very/long/path?with=query"}' \
     http://localhost:8080/api/v1/links
# Location: http://localhost:8080/api/v1/links/Ab3dE9x
# X-RateLimit-Remaining: 19
# {"shortCode":"Ab3dE9x","shortUrl":"http://localhost:8080/Ab3dE9x",
#  "longUrl":"https://example.com/some/very/long/path?with=query","createdAt":"2026-12-03T10:15:30Z",
#  "expiresAt":null,"expired":false}

# Optional expiry (ISO-8601 with offset, within 365 days). After it, GET /Ab3dE9x returns 410 Gone.
curl -H 'Content-Type: application/json' \
     -d '{"url":"https://example.com/sale","expiresAt":"2027-01-01T00:00:00Z"}' \
     http://localhost:8080/api/v1/links

# Follow it -> 302 (curl doesn't follow without -L)
curl -i http://localhost:8080/Ab3dE9x
# HTTP/1.1 302
# Location: https://example.com/some/very/long/path?with=query
# Cache-Control: no-store

# Link details -> 200
curl http://localhost:8080/api/v1/links/Ab3dE9x

# Click statistics -> 200 (clicks appear within moments of the redirect)
curl http://localhost:8080/api/v1/links/Ab3dE9x/stats
# {"shortCode":"Ab3dE9x","totalClicks":1,"uniqueVisitors":1,"clicksPerDay":[{"date":"2026-12-03","clicks":1}],
#  "expiresAt":null,"expired":false}
```

Errors are [RFC 7807](https://www.rfc-editor.org/rfc/rfc7807) problem details (`application/problem+json`):

```bash
curl -H 'Content-Type: application/json' -d '{"url":"ftp://example.com"}' http://localhost:8080/api/v1/links
# 400 {"type":"about:blank","title":"Invalid URL","status":400,"detail":"URL must be absolute and use http or https.","instance":"/api/v1/links"}

curl -H 'Content-Type: application/json' -d '{"url":"https://example.com","expiresAt":"2020-01-01T00:00:00Z"}' http://localhost:8080/api/v1/links
# 400 {"type":"about:blank","title":"Invalid expiry","status":400,"detail":"expiresAt must be in the future.","instance":"/api/v1/links"}

curl http://localhost:8080/NoSuch1
# 404 {"type":"about:blank","title":"Link not found","status":404,"detail":"No link found for short code 'NoSuch1'.","instance":"/NoSuch1"}

# Expired link -> 410 (Cache-Control: no-store, no click recorded)
# {"type":"about:blank","title":"Link expired","status":410,"detail":"Link 'Ab3dE9x' expired at 2027-01-01T00:00:00Z.","instance":"/Ab3dE9x"}

# 21st create within a minute from one IP -> 429, with header Retry-After: 3
# {"type":"about:blank","title":"Too Many Requests","status":429,"detail":"Too many links created from this address. Retry after 3 seconds.","instance":"/api/v1/links"}
```

| Status | When |
|---|---|
| `400` | Invalid URL: not absolute `http`/`https`, no host, over 2048 characters, or pointing at this service. Invalid expiry: `expiresAt` without an offset or unparseable, at or before now, or beyond now + `app.link-expiry.max-horizon`. Also malformed JSON or a missing `url` (with a per-field `errors` map). |
| `404` | Unknown short code (redirect, details, stats). |
| `410` | Redirect (`GET`/`HEAD`) to an expired link (now ≥ `expiresAt`). No `Location`, no click recorded. Details and stats still return `200` with `expired: true`. |
| `429` | Link creation rate limit exceeded; see `Retry-After`. |
| `503` | No unique short code after 3 attempts (astronomically rare); safe to retry. |

## Configuration

Application settings live under `app.*` in [`application.yml`](src/main/resources/application.yml) and are bound to
validated `@ConfigurationProperties` records. Any setting can be overridden with an environment variable. The
named variables below are wired explicitly; the rest use Spring's relaxed binding, for example
`APP_RATELIMIT_CREATELINKS_CAPACITY=50`.

| Setting | Env variable | Default | Meaning |
|---|---|---|---|
| `app.analytics.ip-hash-secret` | `IP_HASH_SECRET` | dev value, allowed **only** with the `local`/`test` profile | HMAC key for client IPs. **Required in any real environment.** Changing it restarts unique-visitor counting. |
| `app.base-url` | `APP_BASE_URL` | `http://localhost:8080` | Public base for `shortUrl`. URLs on this host are rejected (no redirect loops). |
| `app.short-code.length` | `APP_SHORTCODE_LENGTH` | `7` | Base62 characters per generated code (1–32). |
| `app.short-code.max-attempts` | `APP_SHORTCODE_MAXATTEMPTS` | `3` | Insert attempts on a code collision before `503`. |
| `app.link-cache.ttl` | `LINK_CACHE_TTL` | `24h` | Redis TTL for `link:v2:<code>` entries (capped at the link's expiry). |
| `app.link-expiry.max-horizon` | `LINK_EXPIRY_MAX_HORIZON` | `365d` | Latest allowed `expiresAt` is now + this (must be positive). |
| `app.rate-limit.create-links.capacity` | `APP_RATELIMIT_CREATELINKS_CAPACITY` | `20` | Burst size per client IP for `POST /api/v1/links`. |
| `app.rate-limit.create-links.refill-period` | `APP_RATELIMIT_CREATELINKS_REFILLPERIOD` | `1m` | `capacity` tokens are refilled evenly over this period. |
| `app.rate-limit.max-tracked-clients` | `APP_RATELIMIT_MAXTRACKEDCLIENTS` | `100000` | Most client buckets kept in memory (LRU beyond that). |
| `app.rate-limit.idle-expiry` | `APP_RATELIMIT_IDLEEXPIRY` | `10m` | Bucket dropped after this long idle (must be ≥ refill period). |
| `spring.datasource.url` / `username` / `password` | `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local Postgres, `urlshortener` | Database connection. |
| `spring.data.redis.host` / `port` | `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis connection (500 ms command and connect timeout). |
| `server.port` | `PORT` | `8080` | HTTP port. |
| `server.forward-headers-strategy` | `FORWARD_HEADERS_STRATEGY` | `none` | Set to `native` or `framework` **only** behind a trusted proxy, so the client IP comes from `X-Forwarded-For`. |
| `spring.profiles.active` | `SPRING_PROFILES_ACTIVE` | none | `local` (used by `spring-boot:run`) and `test` allow the dev IP-hash secret. |

The async click executor (`spring.task.execution.*`: 2–8 threads, queue 10,000, 10 s drain on shutdown) and the
health groups (`management.*`) are also in `application.yml`.

## Testing

```bash
./mvnw verify    # unit + integration tests; needs Docker for Testcontainers
```

- **Unit tests** (`*Test`, Surefire) cover services and components in isolation with mocks and fake clocks:
  code generation, URL validation, collision retry, IP hashing, click publishing and truncation, the rate limiter,
  and the cache error handling.
- **Integration tests** (`*IT`, Failsafe) start the whole app against **real PostgreSQL and Redis via
  Testcontainers**, not H2 or mocks. They share one set of containers per JVM (`IntegrationTestBase`, `test`
  profile). Highlights:
  - Real unique-constraint collisions → retry, then `503`.
  - The raw IP never reaches the database: every row is cast to text and searched.
  - A redirect still returns `302` when click recording fails.
  - No database query on a cached redirect (Hibernate statistics).
  - The Redis container is **paused** to prove fall-through and a `DEGRADED` (not down) health status.
  - The `(capacity + 1)`th create returns `429`.
  - Queued clicks are flushed on graceful shutdown.
  - The OpenAPI document covers every response.
- **CI:** the `service` job in [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) runs `./mvnw verify` in
  `service/` on every push and pull request to `main` (Temurin 21, Maven cache) and uploads the test reports when a build fails.
- **Smoke test:** `scripts/smoke-test.sh [base-url]` checks a running instance end to end.
