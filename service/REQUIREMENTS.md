# Requirements — URL Shortener (Layer 1)

## 1. Functional requirements

### FR-1 Create a short link
- `POST /api/v1/links` with body `{ "url": "https://...", "alias": "spring-sale" }` (`alias` optional).
- Validates the URL: required, absolute, scheme `http` or `https`, has a host, max 2048 characters.
- Rejects URLs whose host is this service's own host (from `app.base-url`, case-insensitive), so a
  short link can never point at another short link and create a redirect loop.
- Without an `alias` (absent or `null`): generates a 7-character random base62 short code and persists
  the mapping. On a short code collision it retries with a new code, up to 3 attempts in total, then
  returns `503`.
- With an `alias` (custom short code, FR-1a): the alias itself is the short code.
- Returns `201 Created`, a `Location` header, and `{ shortCode, shortUrl, longUrl, createdAt }`.
- Submitting the same long URL again creates a **new, different** short code.
- Invalid input → `400 Bad Request` (RFC 7807 problem detail).

### FR-1a Custom alias
- Only at creation; links stay immutable (no endpoint to add or change an alias later).
- Format: 3-32 characters, ASCII letters, digits, `-` and `_`, starting and ending with a letter or
  digit (`^[0-9A-Za-z](?:[0-9A-Za-z_-]{1,30})[0-9A-Za-z]$`). Present but empty or blank is invalid
  (not treated as omitted).
- **Case-sensitive** like generated codes: `Promo` and `promo` are different links.
- Reserved (compared case-insensitively against the whole alias): `api`, `actuator`, `swagger-ui`,
  `swagger`, `v3`, `health`, `error`, `admin`.
- Invalid or reserved alias → `400` ProblemDetail (title `Invalid alias`); nothing is saved. The URL is
  validated first, so an invalid URL is reported as `Invalid URL` regardless of the alias.
- Alias already used as a short code (another alias or a generated code) → `409 Conflict` ProblemDetail
  (title `Alias already in use`). Detected from the database UNIQUE constraint, so two concurrent
  requests for the same alias give exactly one `201` and one `409`. No retry, no fallback to a random code.
- First come, first served, under the same rate limit as every other create (NFR-3).
- Aliased links redirect, are cached and are counted in stats exactly like generated codes.

### FR-2 Redirect
- `GET /{shortCode}` (1-32 letters, digits, `-` or `_`) → `302 Found` with `Location: <longUrl>` and `Cache-Control: no-store`.
- Unknown code → `404 Not Found`.
- Every successful redirect records one click event (FR-3).

### FR-3 Record clicks
- Each redirect stores: link reference, timestamp, **hashed** client IP, user agent (truncated to
  512 characters), referrer (truncated to 2048 characters).
- The raw IP address is **never** persisted or logged. It is hashed on the request thread, so even
  the in-memory click event only carries the hash.
- Recording a click must not noticeably slow down or fail the redirect: it happens asynchronously,
  and any failure (hashing, a full queue, a database error) is logged and the click dropped.

### FR-4 Link analytics
- `GET /api/v1/links/{shortCode}/stats` → total clicks, unique visitors (distinct IP hashes;
  clicks with an unknown IP are not counted), and clicks per **UTC** day, oldest first (days with
  no clicks are omitted).
- Stats are eventually consistent: a click may take a moment to appear after its redirect.
- Unknown code → `404 Not Found`.

### FR-5 API documentation
- OpenAPI spec at `/v3/api-docs`, Swagger UI at `/swagger-ui.html`.

## 2. Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-1 Performance | Redirect lookups are served from Redis on a cache hit (cache-aside, key `link:<code>`, TTL `app.link-cache.ttl`, default 24 h); only a miss queries Postgres. Unknown codes are never cached. Target p95 < 50 ms in-region. |
| NFR-2 Uniqueness | Short codes (generated and aliases) are unique, enforced by a DB constraint; generated-code collisions retried up to 3 times, a taken alias is `409`. |
| NFR-3 Abuse protection | `POST /api/v1/links` is rate-limited per client IP: token bucket, burst 20, refilled evenly over 1 min (`app.rate-limit.create-links.*`). Over the limit → `429` ProblemDetail with `Retry-After` (seconds until the next token). Allowed requests get `X-RateLimit-Remaining`. Every create attempt counts, including invalid ones. Redirects and stats are never limited. |
| NFR-4 Privacy | Client IPs stored only as HMAC-SHA256 with a server-side secret. |
| NFR-5 Resilience | If Redis is unavailable, redirects fall back to Postgres (degraded, not down). Each cache read/write fails after at most the 500 ms Redis timeout and is logged, so redirects slow down but keep working. `/actuator/health` reports Redis as `DEGRADED` (HTTP 200); readiness depends on the database only. |
| NFR-6 Maintainability | Package-by-feature, Flyway-versioned schema, tests run against real Postgres/Redis via Testcontainers. |
| NFR-7 Observability | `/actuator/health` (with `db` and `redis` components), `/actuator/health/liveness`, `/actuator/health/readiness`. |

## 3. Assumptions

1. **No authentication** — anyone can create links and view stats. Stats are therefore public to
   anyone who knows the short code.
2. **Links never expire** in this layer. `expires_at` exists in the schema but is always `NULL`.
3. **Custom aliases are first come, first served** with no ownership (there is no auth). Known
   limitations: anyone can squat attractive names (only the per-IP rate limit slows this down), and
   there is no offensive-word or brand blocklist, so deceptive or offensive aliases are possible.
4. **Links are immutable** — no update or delete endpoints. This makes caching trivially correct.
5. Short codes and aliases are **case-sensitive** (`abc1234` ≠ `ABC1234`) — required for base62.
6. The long URL is stored as submitted (after validation); no normalization or reachability check.
7. Click recording is **in-process asynchronous** (Spring event + `@Async` listener on a bounded
   queue): a crash may lose in-flight clicks, and clicks are dropped if the queue is full.
   On a **graceful** shutdown the executor waits up to 10 s
   (`spring.task.execution.shutdown.await-termination-period`) for queued clicks to be saved;
   clicks still queued after that are lost. HEAD requests redirect but are not counted as clicks.
   Acceptable for a take-home; a durable queue would be used in production.
8. The client IP is taken from the connection, or from `X-Forwarded-For` only when running behind a
   trusted proxy (`server.forward-headers-strategy`).
9. Rate limiting is **per application instance** (in-memory buckets). Fine for a single instance;
   with N instances behind a load balancer a client effectively gets up to N× the limit. Buckets
   are kept in a Caffeine cache bounded to 100k clients and dropped after 10 min idle, so memory
   stays flat under a flood of distinct IPs. **Production option:** move buckets to Redis with
   Bucket4j's `ProxyManager` (e.g. `bucket4j-redis` with Lettuce) for one shared limit across
   instances; this adds a Redis round trip to each create and needs a policy for Redis outages.
10. Single region, single Postgres primary.

## 4. Open questions

1. Should duplicate submissions of the same URL return the existing code instead? (Current decision:
   no — always new code.)
2. Who may view analytics? With no auth, stats are public. Is that acceptable, or should stats
   require an owner token?
3. Should we block malicious/phishing destinations (e.g. a Safe Browsing check)? (Self-referencing
   URLs are already rejected; see FR-1.)
4. Is losing a small number of click events on crash acceptable, or is exactly-once analytics required?
5. Should rate limits be global across instances (Bucket4j + Redis `ProxyManager`) rather than per instance?
6. Do we need bot filtering (e.g. exclude link-preview crawlers from click counts)?
7. Data retention: how long should click events be kept?
8. Expected scale (links/day, redirects/sec) — affects whether `click_event` needs partitioning.
9. Custom domains per customer?
