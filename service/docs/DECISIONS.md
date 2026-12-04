# Design decisions

Each decision lists the choice, the alternatives considered, and why. The short version lives in the
decisions table in [CLAUDE.md](../CLAUDE.md). Change both together. Scope and open questions are in
[REQUIREMENTS.md](../REQUIREMENTS.md).

## Contents

1. [Short codes](#1-short-codes)
2. [Uniqueness and collisions](#2-uniqueness-and-collisions)
3. [Redirect status](#3-redirect-status)
4. [Duplicate long URLs](#4-duplicate-long-urls)
5. [URL validation](#5-url-validation)
6. [Authentication](#6-authentication)
7. [Client IP privacy](#7-client-ip-privacy)
8. [Click recording](#8-click-recording)
9. [Redirect caching](#9-redirect-caching)
10. [Health and Redis outages](#10-health-and-redis-outages)
11. [Rate limiting](#11-rate-limiting)
12. [Schema management](#12-schema-management)
13. [Code structure](#13-code-structure)
14. [Errors](#14-errors)
15. [Testing](#15-testing)
16. [Packaging and deployment](#16-packaging-and-deployment)
17. [Deliberately not built yet](#17-deliberately-not-built-yet)
18. [QR codes](#18-qr-codes)
19. [Limitations and trade-offs](#limitations-and-trade-offs)

---

## 1. Short codes

**Choice:** 7 random base62 characters (`[0-9A-Za-z]`) from `SecureRandom`. Length is configurable.

| Alternative | Why not |
|---|---|
| Sequential ID encoded in base62 | Guaranteed unique and short, but **enumerable**: anyone can walk `…/aaaaab`, `…/aaaaac` and harvest every link. |
| Hash of the long URL (truncated) | Deterministic, so the same URL always gets the same code (conflicts with decision 4). Truncated hashes still collide and need handling. |
| UUID | Unique without coordination, but 22+ characters defeats the purpose of a *short* link. |
| Pre-generated key pool | Removes collisions from the request path, but adds a component to run and refill. Not worth it at this scale. |

62^7 ≈ 3.5 trillion codes. Even with 100 million links stored, a new random code collides with
probability about 0.003%. Codes are case-sensitive, which base62 requires.

## 2. Uniqueness and collisions

**Choice:** a `UNIQUE` constraint on `url_mapping.short_code` is the source of truth. On a violation of
*that* constraint the service retries with a new code, **3 attempts in total**, then returns `503`. Each
attempt runs in its own transaction, because a failed insert aborts the Postgres transaction.

| Alternative | Why not |
|---|---|
| Check "does this code exist?" then insert | Race condition: two requests can both see "free". The constraint is needed anyway. |
| Retry forever | A bug (e.g. a broken random source) would turn into a hang. Three attempts make a real collision storm visible as a `503`. |
| `INSERT … ON CONFLICT DO NOTHING` | Works, but hides which constraint fired. Catching the named constraint means other integrity errors are never retried by mistake. |

## 3. Redirect status

**Choice:** `302 Found` with `Cache-Control: no-store`. Never `301`.

| Alternative | Why not |
|---|---|
| `301 Moved Permanently` | Browsers and proxies cache it indefinitely, so repeat clicks never reach us. Analytics undercount and a link could never be changed or expired. |
| `307` / `308` | `307` is equivalent for GET. `302` is the most widely understood. `308` is permanent, with the same caching problem as `301`. |

`HEAD` requests get the same redirect but aren't counted as clicks: they come from link checkers, not visitors.

## 4. Duplicate long URLs

**Choice:** every submission gets a **new** code, even for a URL shortened before.

| Alternative | Why not |
|---|---|
| Return the existing code | Needs a lookup or unique index on the long URL, with its own race and index cost. Two people sharing the same URL would also share one set of statistics. |

Creation stays a pure insert, and each code has its own analytics. Open question 1 in REQUIREMENTS.md tracks this.

## 5. URL validation

**Choice:** absolute `http`/`https` URL with a host, at most 2048 characters, and **not on this service's
own host** (from `app.base-url`). Bean Validation handles blank and length; `LongUrlValidator` handles the rest.

- **Other schemes** (`javascript:`, `data:`, `file:`, `ftp:`) are refused. They're a safety risk in a redirect, or useless.
- **Own-host links** are refused. A short link to a short link can loop, and it hides the real destination.
  The check compares the host only, so with the dev base URL every `localhost` URL is rejected.
- **No reachability check or phishing scan.** That's open question 3.

## 6. Authentication

**Choice:** none in Layer 1. Rate limiting is the abuse control. See the limitations on public stats and health details.

## 7. Client IP privacy

**Choice:** store only `HMAC-SHA256(ip, secret)` as 64 lowercase hex characters, never the raw IP. The secret
comes from the `IP_HASH_SECRET` environment variable, and startup **fails** if the development default is
used outside the `local`/`test` profiles. A database `CHECK` constraint only allows 64 hex characters in `ip_hash`.

| Alternative | Why not |
|---|---|
| Store the raw IP | Personal data with no need to keep it. |
| Plain SHA-256 of the IP | **Reversible:** there are only 2^32 IPv4 addresses, so a laptop can hash them all in minutes. |
| Truncate the IP (e.g. /24) | Still partially identifying, and unique-visitor counts get much worse. |
| Don't store anything about the client | No unique-visitor metric. |

The IP is hashed **on the request thread**, before the click event is created. The raw address never
reaches the async worker, the event object, the logs or the database. Tests check the database rows and the full test log.

## 8. Click recording

**Choice:** `link/` publishes an in-process Spring event (`LinkClickedEvent`), and `analytics/` saves it in an
`@Async` listener on a **bounded** executor: 2–8 threads, queue 10,000. Every failure (hashing, a full queue,
the database) is logged and the click dropped. On graceful shutdown the executor drains its queue for up to 10 s;
it's declared to depend on JPA, so the database is still open while it drains.

| Alternative | Why not |
|---|---|
| Synchronous insert in the redirect | Adds database write latency to the hot path, and a database hiccup would fail the redirect. |
| Message broker (Kafka, RabbitMQ, SQS) | Durable and scalable, but a whole new piece of infrastructure for a take-home. This is the production path. |
| Transactional outbox | Durable without a broker, but the redirect would then need a database write again. |
| Unbounded executor queue | Under a traffic spike, memory grows until the JVM dies. |

The event is also the module boundary: `link/` doesn't know that `analytics/` exists.

## 9. Redirect caching

**Choice:** Redis cache-aside on the redirect lookup only (`LinkLookup`, `@Cacheable`).

- **What's cached:** a small `LinkTarget(id, shortCode, longUrl)` record, stored as **JSON** under
  `link:<code>` with TTL `app.link-cache.ttl` (24 h).
- **Misses** (unknown codes) are **never cached**, so a link created right after a 404 works immediately.
- **The details and stats endpoints** read Postgres directly.

| Alternative | Why not |
|---|---|
| Cache the JPA entity | Couples the cache to persistence internals (lazy fields, proxies) and to JDK serialization. |
| JDK serialization | Not human-readable, brittle across class changes, and a known deserialization attack surface. The JSON serializer is typed to `LinkTarget`, with no class names in the payload. |
| In-process cache (Caffeine) only | Faster, but each instance has its own cold cache and nothing is shared. Could be added as an L1 later. |
| No cache | The redirect is the hot path, and Postgres would take every click. |

Caching is safe because mappings are **immutable** today. Expiry will change that (section 17).

## 10. Health and Redis outages

**Choice:** Redis is optional.

- **Cache errors:** every cache get, put, evict or clear error is logged and swallowed (`FallThroughCacheErrorHandler`), so a failed read acts as a miss and the lookup reads Postgres.
- **Timeouts:** Redis command and connect timeouts are 500 ms.
- **Health:** Redis down is reported as **`DEGRADED`** (HTTP 200), not `DOWN`.
- **Readiness** includes only `readinessState` and `db`, so losing the cache never takes instances out of rotation. Liveness includes only `livenessState`.

| Alternative | Why not |
|---|---|
| Default health (Redis down → whole app `DOWN`, 503) | An orchestrator would stop routing traffic to every instance at once, turning a cache outage into a full outage. |
| Leave Redis out of health entirely | The outage would be invisible. `DEGRADED` keeps it visible without causing harm. |

## 11. Rate limiting

**Choice:** a Bucket4j token bucket per client IP on **`POST /api/v1/links` only**. The defaults are a burst of
20, refilled evenly over 1 minute.

- **Where:** a `HandlerInterceptor` in `common/`, so `link/` doesn't know about it.
- **Storage:** buckets live in a **Caffeine** cache bounded to 100k clients and evicted after 10 min idle.
  The idle expiry must be at least the refill period, so an evicted bucket would have been full anyway.
- **Responses:** over the limit, `429` problem details with `Retry-After`; allowed requests get `X-RateLimit-Remaining`.
- **What counts:** every create attempt, including invalid ones, so bad requests can't probe the endpoint for free.

| Alternative | Why not |
|---|---|
| `ConcurrentHashMap` per IP | Unbounded: a flood of distinct IPs (trivial with IPv6) is a memory leak. |
| Bucket4j `ProxyManager` on Redis | One shared limit across instances. **The production option**, but it adds a Redis round trip to every create and needs a policy for when Redis is down. |
| API gateway / WAF limits | The right place in production, but outside this codebase. |
| Interval refill (20 per fixed window) | Allows bursts at window edges, and `Retry-After` can be up to 60 s. Even refill is smoother. |
| Limit redirects too | Redirects are cheap, cached and the product's purpose. Limiting them hurts legitimate popular links. |

## 12. Schema management

**Choice:** Flyway migrations only, with JPA `ddl-auto: validate`. Applied migrations are never edited.
`expires_at` and a `VARCHAR(32)` `short_code` were added up front so expiry and custom aliases need no
column change. Hibernate validating the schema caught a real mismatch (`CHAR(64)` vs `VARCHAR`) during development.

| Alternative | Why not |
|---|---|
| `ddl-auto: update` | Silent, unreviewed, not reversible, and different on every environment. |
| Liquibase | Equivalent. Flyway's plain SQL is simpler to read and review. |

## 13. Code structure

**Choice:** package by feature (`link/`, `analytics/`, `common/`) with one-way dependencies.
`analytics → link → common`, with `link/` publishing an event instead of calling analytics.

- **Controllers are thin**; logic lives in services.
- **DTOs are records**, and there's no Lombok.
- **Configuration** is bound to validated `@ConfigurationProperties` records under `app.*`.

| Alternative | Why not |
|---|---|
| Layers (`controller/`, `service/`, `repository/`) | One feature change touches every layer, and nothing stops features from reaching into each other. |
| Separate Maven modules | Enforced boundaries, but heavy for this size. Packages plus conventions are enough. |

## 14. Errors

**Choice:** all errors are RFC 7807 `ProblemDetail`, rendered by a single `@RestControllerAdvice` in `common/`.

- **Feature errors** are thrown as subclasses of Spring's `ErrorResponseException` (`LinkNotFoundException`,
  `RateLimitExceededException`, …), so `common/` never imports feature types.
- **Validation errors** add an `errors` map with one message per field (request body) or parameter (method
  validation, e.g. the QR `size`).
- **Unexpected exceptions** become a generic 500 that doesn't leak internals.

## 15. Testing

**Choice:** unit tests for logic, plus `@SpringBootTest` integration tests against **real PostgreSQL and Redis
via Testcontainers**. Containers are shared per JVM. Tests that need to control startup or shutdown build
their own context against the same containers. `RedisOutageIT` has a 60 s JUnit `@Timeout` (separate thread) on the class *and* on its pause/unpause lifecycle
methods (a class-level timeout doesn't cover those), so a stalled Docker call fails fast instead of hanging CI.

| Alternative | Why not |
|---|---|
| H2 / embedded Redis | Behaves differently from production: constraint names, `CHAR` vs `VARCHAR`, `to_char`, time zones. Two real bugs were caught only because the tests used the real database: the `CHAR(64)` mapping of `ip_hash`, and queued clicks being lost on shutdown because JPA closed first. |
| Mocks for everything | Can't prove "the raw IP never reaches the DB", "no query on a cache hit", or "302 while Redis is paused". |

## 16. Packaging and deployment

**Choice:** a multi-stage `Dockerfile`.

- **Build stage:** the Maven wrapper on a JDK 21 image, with the dependency cache mounted.
- **Runtime stage:** Spring Boot's layered jar on **`eclipse-temurin:21-jre-alpine`**, about 180 MB smaller than the Ubuntu JRE.
- **Security:** runs as **non-root** (uid 10001), with a `HEALTHCHECK` on readiness.
- **Compose:** `docker compose up --build` starts the app after healthy Postgres and Redis. `IP_HASH_SECRET`
  comes from `.env` (git-ignored; `.env.example` is committed).

Tests are skipped inside the image build because the integration tests need Docker. They run in `mvn verify` and CI.

## 17. Deliberately not built yet

Reserved for the Layer 2 brownfield change:

- **Custom aliases:** `short_code VARCHAR(32)` already fits them.
- **Link expiry:** `url_mapping.expires_at` exists and is always `NULL`. When it's built:
  - Expired links must resolve as not found or gone.
  - The Redis entry must not outlive `expires_at`: add `expiresAt` to `LinkTarget` and use a per-entry TTL or
    check after reading. See also "cache format versioning" below.

## 18. QR codes

**Choice:** `GET /api/v1/links/{shortCode}/qr` renders a PNG with **ZXing** (`core` to encode, `javase`'s
`MatrixToImageWriter` to write the PNG) in `link/QrCodeGenerator`.

- **Content:** the same `shortUrl` as the JSON API. `ShortUrls.of(baseUrl, code)` builds it for both
  `LinkResponse` and the QR endpoint, so they can't drift (no doubled `/`).
- **Rendering:** ZXing defaults: error correction L, 4-module quiet zone, black on white, UTF-8. PNG only.
- **Size:** `size` 64–1024 px (default 256), checked with `@Min`/`@Max` before anything is rendered. The cap
  is the abuse control, since the endpoint is not rate limited.
- **Lookup:** `LinkService.getByShortCode` (Postgres, like the details endpoint), so it is never cached,
  never counted as a click, and an unknown code gets the usual 404.
- **No `Cache-Control`** header is set. Links are immutable, but caching policy was out of scope.
- **Dependencies:** `javase`'s transitive `jcommander` and `jai-imageio-core` are excluded; they serve ZXing's
  command-line tools, and `MatrixToImageWriter` needs only `javax.imageio`.

| Alternative | Why not |
|---|---|
| QRGen | A thin wrapper over ZXing; adds a dependency without adding anything we need. |
| Hand-written encoder | QR encoding (Reed-Solomon, masking, versions) is easy to get subtly wrong. |
| External QR service | Adds a network dependency and leaks every short URL to a third party. |
| SVG or other formats | Not required. Would mean format negotiation via `Accept` or a parameter. |

**Pitfalls for future changes:**

- The mapping has **no `produces = "image/png"`**: with it, Spring can't render 400/404 `application/problem+json`
  bodies. The content type is set on the `ResponseEntity` instead.
- Don't put `@Validated` on `LinkController`. Spring 6.1+ built-in method validation raises
  `HandlerMethodValidationException`, which `GlobalExceptionHandler` turns into a 400 with an `errors` map keyed by
  parameter name. With `@Validated`, the AOP proxy throws `ConstraintViolationException` instead, which becomes a 500.
- A non-integer `size` gets Spring's default type-mismatch 400 ProblemDetail.

---

## Limitations and trade-offs

These are known and accepted for Layer 1. Each has a production fix.

| Limitation | Impact | Production fix |
|---|---|---|
| **Per-instance rate limits** | With N instances behind a load balancer, a client gets up to N× the limit. Restarts reset buckets. | Bucket4j `ProxyManager` on Redis (one shared bucket per client), or limits at the gateway. |
| **IPv6 /64 bypass** | Limits are per full address. One IPv6 subscriber usually controls a whole /64 (2^64 addresses), so they can rotate addresses and avoid the limit. Each new address also takes a slot in the bucket map. | Key IPv6 clients by their /64 prefix (and IPv4 optionally by /24 under attack). Add auth-based quotas. |
| **Shared-NAT buckets** | Everyone behind one public IP (office, campus, mobile carrier NAT) shares one bucket and can be limited together. | Authenticated per-user or per-API-key quotas. Higher limits for known networks. |
| **~1 s redirect latency during a Redis outage** | Each redirect waits for a cache read *and* a cache write to time out (500 ms each), then serves from Postgres. Measured 1.03 s with Redis stopped. One or two warnings are logged per redirect. There's no circuit breaker. | A circuit breaker (e.g. Resilience4j) or a short "Redis is down" flag that skips the cache for a while, a lower timeout, and rate-limited logging. |
| **Cache format versioning** | Entries are JSON of `LinkTarget` with no version. If a field is **added** (e.g. `expiresAt`), entries written before the deploy deserialize with the field missing (null) for up to the 24 h TTL. For expiry that would mean "never expires". An incompatible change self-heals: the read error falls through and the entry is overwritten. | Put a version in the key prefix (`link:v2:`) whenever `LinkTarget` changes, or flush the cache on deploy. |
| **In-process async clicks** | Clicks still queued when the JVM crashes or is killed are **lost**. A graceful shutdown drains for up to 10 s. When the 10,000 queue is full, new clicks are dropped (logged). Stats are eventually consistent. | A durable queue (Kafka/SQS) or a transactional outbox, with idempotent consumers. |
| **Public stats and health details** | No auth: anyone who knows or guesses a short code can read its statistics. `/actuator/health` shows component details (database type, Redis status) to anyone. | Owner tokens or auth on stats (open question 2). `show-details: when-authorized`, and actuator on a separate management port. |
| **Bot and preview traffic counted** | Link-preview crawlers (chat apps, social networks), scanners and bots that send `GET` are counted as clicks and visitors. `HEAD` is excluded, but most previewers use `GET`. | User-agent filtering of known bots, a separate "bot" flag, and excluding prefetch requests (open question 6). |
| **QR size not exact for very long base URLs** | ZXing pads to the requested size only if the symbol plus quiet zone fits. Our short URLs (under 50 chars) fit easily at 64 px, but an `app.base-url` longer than roughly 200 characters could produce an image larger than a small requested `size`. | Raise the minimum `size` or scale the image down for long content. |
| **Unthrottled QR rendering** | Each QR request renders an image of up to 1024 x 1024 px with no rate limit, so a flood costs CPU and heap. | Rate limit or cache the endpoint (e.g. `Cache-Control` plus a CDN, since links are immutable). |
| **Other** | No phishing/malware check on destinations (open question 3). Days are UTC only. Click retention is unlimited (open question 7). The client IP depends on `server.forward-headers-strategy` being correct behind a proxy: wrong settings either record the proxy's IP or trust spoofable `X-Forwarded-For` headers. | Safe Browsing checks, per-timezone stats, a retention job, and a documented proxy setup. |
