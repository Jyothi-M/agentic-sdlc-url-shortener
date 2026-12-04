# CLAUDE.md

Guidance for Claude Code (and any agent) working in `service/`, the Layer 1 module of this monorepo
(see `../CLAUDE.md` for the repository layout and rules). **Paths and commands below are relative to
`service/`;** CI is defined in `../.github/workflows/ci.yml` (job `service`).

## Project context

URL shortener service — **Layer 1** of a take-home assignment. A later **Layer 2** (an agentic
SDLC orchestrator) will make brownfield changes to this codebase, so the code must stay small,
modular, conventional, and well-tested. Optimize for *readability and predictability* over cleverness.

See `REQUIREMENTS.md` for functional/non-functional requirements, assumptions, and open questions, and
`docs/DECISIONS.md` for each decision's alternatives and the known limitations.

## Tech stack

- Java 21, Spring Boot 3.5.x, Maven
- PostgreSQL 16 (system of record), schema managed by **Flyway**
- Redis 7 (read-through cache for `short_code -> long_url`)
- **Bucket4j** for rate limiting
- **springdoc-openapi** for OpenAPI docs + Swagger UI
- **ZXing** (`core` + `javase`) for QR code PNGs
- **Testcontainers** for integration tests (real Postgres/Redis; no H2)

## Commands

```bash
docker compose up -d postgres redis   # start dependencies for local dev
mvn spring-boot:run                   # run the app with the `local` profile (http://localhost:8080)
mvn verify                            # compile + unit + integration tests (needs Docker for Testcontainers)
docker compose up --build             # whole system in Docker (needs IP_HASH_SECRET in .env; see .env.example)
scripts/smoke-test.sh [base-url]      # create a link, follow it, print stats against a running instance
```

Swagger UI: `http://localhost:8080/swagger-ui.html` · OpenAPI JSON: `/v3/api-docs`

## Architecture: package by feature

```
com.jyothi.urlshortener
├── link/        # create short links, resolve + redirect, QR codes (controller, service, repository, entity, DTOs)
├── analytics/   # record click events, expose click stats
└── common/      # cross-cutting: error handling, rate limiting, config, IP hashing, clock
```

Rules:
- A feature package owns its controller, service, repository, entity, and DTOs. Do **not** create
  top-level `controller/`, `service/`, `repository/` layers.
- `common/` must not depend on `link/` or `analytics/`.
- `analytics/` may depend on `link/` (it references a link); `link/` must not depend on `analytics/`
  internals — the redirect path publishes a click via a small interface/event, not by calling
  analytics repositories directly.
- Controllers are thin; business logic lives in services. Use Java `record`s for DTOs. No Lombok.

## Key decisions (do not change without updating this file, REQUIREMENTS.md and docs/DECISIONS.md)

| Decision | Choice | Why |
|---|---|---|
| Short code | 7-char random **base62** via `SecureRandom` | 62^7 ≈ 3.5 trillion codes; random (not sequential) so codes are not enumerable/guessable. |
| Uniqueness | `UNIQUE` constraint on `url_mapping.short_code`; on violation retry with a new code, **3 attempts in total** (`app.short-code.max-attempts`), then fail with 503 | The DB is the source of truth for uniqueness; no check-then-insert race. Collisions are astronomically rare, so 3 attempts is plenty. |
| Redirect status | **302 Found** (never 301) + `Cache-Control: no-store` | 301 is cached by browsers, so repeat clicks would never hit us and analytics would undercount. |
| URL validation | Absolute `http`/`https` with a host, max 2048 chars; **reject URLs pointing at our own host** (`app.base-url`) | Shortening our own short links can create redirect loops and hides the real destination. |
| Duplicate long URLs | Each submission gets a **new code** | Keeps creation a pure insert (no lookup/dedup race), and per-submission analytics stay separate. |
| Auth | **None** for now | Out of scope for Layer 1. Rate limiting is the abuse control. |
| IP storage | Store **HMAC-SHA256(ip, secret)** hex in `click_event.ip_hash`; **never** the raw IP | Privacy. A plain SHA-256 of an IPv4 address is reversible by brute force (only 2^32 inputs), so a server-side secret (`app.analytics.ip-hash-secret`) is required. Startup fails if the dev default is used outside the `local`/`test` profiles. |
| Click recording | `link/` publishes a `LinkClickedEvent` (IP already hashed); `analytics/` saves it in an `@Async` `@EventListener` on a bounded executor | Redirect latency is unaffected and a failure (hashing, full queue, DB error) is logged and the click dropped; it never fails the redirect. |
| Caching | Redis cache-aside on the redirect lookup only (`LinkLookup`, `@Cacheable`). Caches the small `LinkTarget` record (not the JPA entity) as **JSON** under `link:<code>`, TTL `app.link-cache.ttl` (24 h). Misses are never cached. Cache errors are logged and fall through to Postgres (`FallThroughCacheErrorHandler`). | Redirect is the hot path; mappings are immutable today, so caching is safe. JSON is readable and avoids JDK deserialization risks. Redis is optional: an outage slows redirects but never fails them. |
| Health | Readiness = `readinessState` + `db` only; Redis is reported as `DEGRADED` (HTTP 200), never `DOWN` | Losing a cache must not take instances out of rotation. |
| Rate limiting | Bucket4j token bucket per client IP (`request.getRemoteAddr()`), **only** `POST /api/v1/links`, via `RateLimitInterceptor` registered in `common/WebConfig` (`link/` doesn't know about it). Buckets in a bounded, expiring Caffeine cache (100k clients, 10 min idle). 429 ProblemDetail + `Retry-After`; `X-RateLimit-Remaining` on success. Per instance (Redis `ProxyManager` is the multi-instance option). | Prevents abuse of the write endpoint without needing auth. A bounded map keeps memory flat when many IPs hit the service. |
| QR codes | `GET /api/v1/links/{shortCode}/qr?size=` → PNG via **ZXing** (`QrCodeGenerator`; defaults: EC level L, 4-module margin). Content is `ShortUrls.of(...)`, shared with `LinkResponse.shortUrl`. `size` 64–1024 (default 256) via `@Min`/`@Max` and Spring's built-in method validation (no `@Validated`; `GlobalExceptionHandler` maps `HandlerMethodValidationException` to 400 + `errors`). No `produces` on the mapping. Uses `LinkService.getByShortCode`: not cached, no click, not rate limited. | Mature, offline library; the content can't drift from `shortUrl`. `produces = image/png` or `@Validated` would break the 400/404 ProblemDetail responses. The size cap bounds the cost of the unthrottled endpoint. |
| Schema | Flyway only; JPA `ddl-auto: validate` | Schema changes are explicit, reviewable, and versioned. |

## Deliberately NOT built yet (reserved for the Layer 2 brownfield demo)

- **Custom aliases** — not implemented. `short_code` is `VARCHAR(32)` so aliases fit without a column change.
- **Link expiry** — not implemented, but `url_mapping.expires_at` (nullable `TIMESTAMPTZ`) already exists
  and is currently always `NULL`. When expiry is added: the resolve path must treat expired links as
  not found/gone, and the Redis cache TTL must not outlive `expires_at` (add `expiresAt` to `LinkTarget`
  and set a per-entry TTL, or check expiry after reading from the cache).

Do not add these features unless the task explicitly asks for them.

## Conventions for changes

- **Never edit an applied Flyway migration.** Add a new `V<n>__description.sql` in
  `src/main/resources/db/migration/`.
- Every behavior change needs tests: unit tests for services, `@SpringBootTest` + Testcontainers
  integration tests for HTTP/DB/Redis behavior.
- Configuration goes in `application.yml` under the `app.*` prefix, bound to `@ConfigurationProperties`
  records; secrets come from environment variables.
- Errors are returned as RFC 7807 `ProblemDetail` via a single `@RestControllerAdvice` in `common/`.
  Feature packages signal HTTP errors by throwing subclasses of Spring's `ErrorResponseException`
  (e.g. `LinkNotFoundException`), so `common/` never imports feature exception types.
- Integration tests extend `IntegrationTestBase` (shared Postgres + Redis containers, started once
  per JVM, `test` profile). The `test` profile raises the create-links rate limit so tests never
  hit 429; `RateLimitIT` uses the `small-rate-limit` profile (capacity 3). Don't assume an empty database: use unique short codes per test.
- Keep `mvn verify` green before considering a task done.
