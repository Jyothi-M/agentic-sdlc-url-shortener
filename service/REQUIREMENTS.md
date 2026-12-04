# Requirements — URL Shortener (Layer 1)

## 1. Functional requirements

### FR-1 Create a short link
- `POST /api/v1/links` with body `{ "url": "https://...", "expiresAt": "2027-01-01T00:00:00Z" }`
  (`expiresAt` optional; see FR-6).
- Validates the URL: required, absolute, scheme `http` or `https`, has a host, max 2048 characters.
- Rejects URLs whose host is this service's own host (from `app.base-url`, case-insensitive), so a
  short link can never point at another short link and create a redirect loop.
- Generates a 7-character random base62 short code and persists the mapping. On a short code
  collision it retries with a new code, up to 3 attempts in total, then returns `503`.
- Returns `201 Created`, a `Location` header, and
  `{ shortCode, shortUrl, longUrl, createdAt, expiresAt, expired }`.
- Submitting the same long URL again creates a **new, different** short code.
- Invalid input → `400 Bad Request` (RFC 7807 problem detail).

### FR-2 Redirect
- `GET /{shortCode}` → `302 Found` with `Location: <longUrl>` and `Cache-Control: no-store`.
- Unknown code → `404 Not Found`.
- Expired link (FR-6) → `410 Gone` ProblemDetail with `Cache-Control: no-store` and no `Location`,
  for both GET and HEAD. No click is recorded.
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
  no clicks are omitted), plus the link's `expiresAt` and `expired` flag. Works for expired links.
- Stats are eventually consistent: a click may take a moment to appear after its redirect.
- Unknown code → `404 Not Found`.

### FR-5 API documentation
- OpenAPI spec at `/v3/api-docs`, Swagger UI at `/swagger-ui.html`.

### FR-6 Link expiry
- `expiresAt` on create is optional: an ISO-8601 date-time **with an offset or `Z`**. Omitted or `null`
  means the link never expires. Stored in `url_mapping.expires_at` (microsecond precision, UTC).
- Rejected with `400` (title "Invalid expiry"), creating no link, when it is malformed (no offset,
  epoch number, garbage), at or before now, or later than now + `app.link-expiry.max-horizon`
  (default 365 days; exactly the horizon is accepted).
- A link is **expired when now ≥ `expiresAt`** (inclusive), per the injected `Clock`. One rule is used
  for redirects (cache hit or DB), click recording and the `expired` flag.
- Expired links stop redirecting immediately (FR-2), even when cached in Redis. The details
  (`GET /api/v1/links/{shortCode}`) and stats endpoints still return `200` with `expiresAt` and `expired`.
- Expiry cannot be changed after creation; expired rows are kept and their codes are not reused.

## 2. Non-functional requirements

| ID | Requirement |
|---|---|
| NFR-1 Performance | Redirect lookups are served from Redis on a cache hit (cache-aside, key `link:v2:<code>`, TTL `app.link-cache.ttl`, default 24 h, capped at the time until the link expires); only a miss queries Postgres. Unknown codes are never cached. Target p95 < 50 ms in-region. |
| NFR-2 Uniqueness | Short codes are unique, enforced by a DB constraint; collisions retried up to 3 times. |
| NFR-3 Abuse protection | `POST /api/v1/links` is rate-limited per client IP: token bucket, burst 20, refilled evenly over 1 min (`app.rate-limit.create-links.*`). Over the limit → `429` ProblemDetail with `Retry-After` (seconds until the next token). Allowed requests get `X-RateLimit-Remaining`. Every create attempt counts, including invalid ones. Redirects and stats are never limited. |
| NFR-4 Privacy | Client IPs stored only as HMAC-SHA256 with a server-side secret. |
| NFR-5 Resilience | If Redis is unavailable, redirects fall back to Postgres (degraded, not down). Each cache read/write fails after at most the 500 ms Redis timeout and is logged, so redirects slow down but keep working. `/actuator/health` reports Redis as `DEGRADED` (HTTP 200); readiness depends on the database only. |
| NFR-6 Maintainability | Package-by-feature, Flyway-versioned schema, tests run against real Postgres/Redis via Testcontainers. |
| NFR-7 Observability | `/actuator/health` (with `db` and `redis` components), `/actuator/health/liveness`, `/actuator/health/readiness`. |

## 3. Assumptions

1. **No authentication** — anyone can create links and view stats. Stats are therefore public to
   anyone who knows the short code.
2. **Links expire only if the client sets `expiresAt`** (FR-6). There is no default expiry; existing
   rows (`expires_at` `NULL`) never expire.
3. **No custom aliases** in this layer.
4. **Links are immutable** — no update or delete endpoints, and the expiry is fixed at creation.
   Cached entries carry `expiresAt`, and expiry is re-checked on every cache hit.
5. Short codes are **case-sensitive** (`abc1234` ≠ `ABC1234`) — required for base62.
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
