# The three scenarios

Each scenario is a real run of the orchestrator (`orchestrator/`) with **headless Claude Code agents** against
`service/`, from the baseline tag `v1.1-layer1`. Each shows decomposition, orchestration and validation, and ends in
a pull request that a human reviewed and that only a human can merge.

| # | Type | Requirement | What it demonstrates | Result |
|---|---|---|---|---|
| 1 | **Greenfield** (new feature) | QR codes for short links | New module and endpoint, new third-party dependency → high-impact design approval, parallel tests/docs/policy-scan, validation gate | PR [#15](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/15), CI green, approved, not merged |
| 2 | **Brownfield** (enhancement) | Links should be able to expire | Codebase reasoning across schema, entity, cache, redirect, API and docs; clarification; **human rejects the design with feedback → re-plan** | PR [#18](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/18), CI green, approved, not merged |
| 3 | **Ambiguous** | "Let users customize their links." | The system **stops and asks** instead of guessing, records the human's answers as a new artifact version, and **re-plans** from the ambiguity check | PR [#17](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/17), CI green, approved, not merged |

Evidence for every run (Markdown run report with the DAG, stage table, decisions and lineage, and the hash-chained
audit trail) is in [`docs/scenarios/evidence/`](scenarios/evidence/). The audit chain of any run can be checked with
`GET /api/v1/runs/{id}/audit/verify` or the dashboard's **Verify chain** button.

All three runs branch from the same baseline, so they are independent and reproducible. Their PRs are left open for
human review: they all touch `LinkController` and the docs, so they would be merged one at a time with a rebase.

---

## Scenario 1: greenfield, QR codes

**Requirement (as given):**

> Add QR code generation for short links: GET /api/v1/links/{shortCode}/qr returns a PNG QR code that encodes the
> short URL. Optional size query parameter in pixels (default 256, min 64, max 1024). Unknown code returns 404
> ProblemDetail.

### Decomposition

- **intake** normalized it into a spec with acceptance criteria (sizes, 404, content type).
- **ambiguity-check** found nothing that needed a human: the requirement states the endpoint, parameters, limits and
  error behaviour.
- **impact-analysis** identified the `link/` package (controller, a new generator), the shared short-URL logic, the
  global error handler, OpenAPI docs and the build, and set `newDependency=true` (ZXing) and `security=true` (a new
  public, CPU-heavy endpoint).
- **design** chose ZXing `core` + `javase` 3.5.3 (excluding unused transitive artifacts), a DB-only lookup (no cache,
  no click recorded), and size validation before any rendering.

### Orchestration

- **design-approval** opened because the change was high impact (new dependency, security). A human reviewed the
  impact report and design in the dashboard and approved.
- **implementation** ran in its own worktree; **tests**, **docs** and **policy-scan** then ran **in parallel** in
  separate worktrees with disjoint write scopes, and **join** merged them in a fixed order.
- **validation** ran `./mvnw verify` on the merged commit (green), and **release-readiness** wrote the checklist and
  risk summary and opened a draft PR. A human approved **final-approval**, but the approve request returned **500**.
  The orchestrator then calls `gh pr view --json …` to mark the PR ready. `gh` 2.106 prints a hint on stderr, and
  the orchestrator parsed stdout and stderr merged together as JSON (`Unrecognized token 'hint'`). The approval was
  recorded, but the PR stayed a draft and no `PR_MARKED_READY` audit event was written. PR #15 was marked ready by
  hand. The same failure hit Scenarios 2 and 3 (PRs #18 and #17).

  The fix, PR [#19](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/19), keeps stdout and stderr separate
  and parses stdout only. Its regression test makes the `gh` stub print the same stderr hint as real `gh`. Against
  the old code the test fails with the production error; with the fix it passes.

### Validation and result

- PR [#15](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/15): 17 files, +613/−17, **all under `service/**`** (allowed-paths policy held); the new dependency was declared in the
  impact report and passed the policy scan.
- Tests added: `LinkQrIT` (endpoint, sizes, 404, 400 under `Accept: image/png`, no click recorded), `QrCodeGeneratorTest`
  (decodes every size with ZXing), `ShortUrlsTest`, OpenAPI and rate-limit coverage.
- The agent's own risk summary rated it **medium** and left items for a human: the ZXing license and vulnerability
  check, the endpoint having no rate limit (the 1024 px cap is the only abuse control), and a manual phone scan.
- Validation gate: `./mvnw verify` green on the merged commit (BUILD SUCCESS, 0 failures). CI: green on both modules
  (the first attempt failed on a Maven Central `HTTP 429` before compiling and passed on re-run).
- Run `d48e00db`: 0 retries, 0 re-plans, 8 of 60 agent calls. It took about 12 minutes: 533 s of run time plus 200 s
  waiting for the human at design approval. Agent cost was about $4.36.

Evidence: [`scenario1-qr-run-report.md`](scenarios/evidence/scenario1-qr-run-report.md), [`scenario1-qr-audit.json`](scenarios/evidence/scenario1-qr-audit.json) (130 events, chain verified).

---

## Scenario 2: brownfield, link expiry

**Requirement (as given):**

> Links should be able to expire. When creating a link, clients can set an optional expiry; expired links must stop
> redirecting.

### Clarification (human answers, recorded as the `clarifications` artifact)

The ambiguity check asked five questions. The answers:

1. Expiry is an optional absolute `expiresAt` (ISO-8601 instant); omitted means never expires.
2. An expired link returns `410 Gone` as a `ProblemDetail` (also for `HEAD`), not cacheable.
3. `expiresAt` at or before now → `400`; a configurable maximum horizon (default 365 days) → `400` if exceeded.
4. Read APIs keep returning `200` with `expiresAt` and a computed `expired` flag.
5. Requests to expired links are not recorded as clicks.

### Codebase reasoning

**impact-analysis** listed 29 affected files across three packages and the docs:

- **`link/`**:
  - the `Link` entity, with `expiresAt` immutable (`updatable = false`);
  - `LinkTarget`, the cached projection, which must now carry `expiresAt`;
  - `LinkLookup` and `LinkCacheConfig` (the Redis cache);
  - `RedirectController`, where expiry must be checked before a click is published;
  - the create API (`CreateLinkRequest`, `LinkController`, `LinkService`, `LinkResponse`);
  - two new exceptions and a new `LinkExpiryProperties`.
- **`analytics/`**: `ClickStatsResponse` and `ClickStatsService`, which must reuse the link rule rather than
  duplicate it.
- **`common/`**: `GlobalExceptionHandler`, which must not import link types.
- **Configuration** (`application.yml`), the affected tests, and `service/` docs.

Flags:

- **`schemaMigration=false`**: `V1__create_url_mapping.sql` already defines `url_mapping.expires_at TIMESTAMPTZ NULL`
  and `Link` already maps it. Existing `NULL` rows mean "never expires", and `ddl-auto=validate` still passes.
- **`security=true`**: the change adds a new untrusted input (`expiresAt`) and changes the access decision on the
  public redirect endpoint.
- **`newDependency=false`**.

The report's risk list is the codebase reasoning in miniature:

- **Cache bypass:** an expired link could keep redirecting from the 24-hour Redis cache unless expiry is checked on
  every cache hit and the key prefix is versioned, so that old entries without `expiresAt` aren't read.
- **Zero TTL:** a zero per-entry TTL means "persist forever" in Spring Data Redis.
- **Click before check:** the click must not be published before the expiry check.
- **One clock and boundary:** create-time validation, redirect and the `expired` flag must use the same injected
  `Clock` and boundary.
- **Precision:** Postgres stores microseconds, while `Instant` can carry nanoseconds.
- **Brittle tests:** existing tests that assert exact JSON would break.

### Orchestration: reject with feedback → re-plan

The first design was **rejected by the human with feedback** (re-plan from design):

> Design is close. Make the expiry rule a single source of truth: one isExpired(now) predicate (expired when now >=
> expiresAt, inclusive) used by the redirect path (cache and DB), the GET details "expired" flag, and click
> recording, always with the injected Clock. The 410 response must carry Cache-Control: no-store. Add boundary tests
> with MutableClock at exactly expiresAt, 1 ms before and 1 ms after, for both a cached and an uncached link.

(`design-feedback v1`, from the human reviewer, on generation 2.)

**design-doc v1** (generation 2) already had the cache rule:

- `expiresAt` in `LinkTarget`;
- a per-entry Redis TTL of `min(app.link-cache.ttl, expiresAt − now)`, at least 1 s;
- the versioned `link:v2:` key prefix;
- expiry checked in `LinkService.resolve` after the cache read, before the click is published;
- the injected `Clock`.

**design-doc v2** (generation 3) opens with a "How feedback v1 is addressed" section. Changes from v1:

| | design-doc v1 | design-doc v2 |
|---|---|---|
| Expiry rule | Written separately on `Link`, `LinkTarget` and in the service | **One rule**, `LinkExpiry.isExpired(expiresAt, now)` (`now >= expiresAt`). It is used by `resolve` (cache hit and DB), by the `expired` flag on details, POST and stats, and by create-time validation |
| `expiresAt` input | Typed as `Instant`, so Jackson would also accept epoch numbers | A `String`, parsed strictly as ISO-8601 with an offset. Numbers, values with no offset and garbage get `400` |
| 410 response | `no-store` | `no-store` set in `LinkExpiredException`, no `Location`, and the detail names the expiry instant |
| Boundary tests | `== now` and `+1 µs` in unit tests, one cached integration case | `MutableClock` at `expiresAt − 1 ms` (302), `expiresAt` (410) and `+1 ms` (410), for an **uncached** link (no Redis key) and a **cached** link (served from cache, with the cache key still present at 410). The click count equals the number of 302 responses |

The rejection created a new artifact version; `design` and everything after it were invalidated and re-ran as a new
generation, while `intake` to `impact-analysis` kept their results. The revised design was approved.

### Validation and result

- PR [#18](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/18): 31 files, +1346/−71, **all under
  `service/**`**. There's no migration and no new dependency, and the policy scan was clean.
- Main code: the new `LinkExpiry`, `LinkExpiryProperties` (`app.link-expiry.max-horizon`, default `365d`),
  `InvalidExpiryException` (400) and `LinkExpiredException` (410 with `no-store`). `Link`, `LinkTarget`, `LinkService`,
  `LinkLookup`, `LinkCacheConfig` (per-entry TTL, `link:v2:`), `RedirectController`, `LinkController`, `LinkResponse`,
  `CreateLinkRequest`, `LinkApiExamples`, `ClickStatsResponse`/`ClickStatsService` and `application.yml` changed.
- Tests added:
  - `LinkExpiryIT`: the boundary matrix, cached and uncached, plus HEAD, clicks and details/stats.
  - `LinkExpiryTest`, `LinkCacheConfigTest` (TTL capping) and the test `MutableClock`.
  - Updates to `LinkServiceTest`, `LinkApiIT`, `RedirectCacheIT` (`link:v2:`, old-format keys ignored),
    `RedisOutageIT` (expired link gives 410 from Postgres during a Redis outage), `ClickAnalyticsIT` and
    `OpenApiDocsIT`.
- Docs: `service/CLAUDE.md`, `REQUIREMENTS.md`, `docs/DECISIONS.md` and `README.md`.
- Validation gate: `./mvnw verify` green on the merged commit (122 unit and 97 integration tests, 0 failures). CI:
  green on both modules.
- Risk summary: **medium**. The change decides whether the public redirect endpoint redirects. The checklist leaves
  three items for a human:
  - the rolling-deploy window, when old instances ignore `expiresAt` both when links are created and when they
    redirect;
  - API consumers accepting the new fields and the new 410 response;
  - the `PT8760H` wording in the horizon error message.
- Final approval: approved by the human, but it hit the same `gh` stderr bug as Scenario 1 (500, PR left as a
  draft). PR #18 was marked ready by hand; fixed in #19.
- Run `855e2d60`: **2 re-plans** (clarification answers, then the design rejection), **0 retries**, 10 of 60 agent
  calls. It took about 26.5 minutes: 1021 s of run time plus 567 s waiting for humans. Agent cost was about $7.81.
- Evidence: [`scenario2-expiry-run-report.md`](scenarios/evidence/scenario2-expiry-run-report.md),
  [`scenario2-expiry-audit.json`](scenarios/evidence/scenario2-expiry-audit.json) (184 events, chain verified).

---

## Scenario 3: ambiguous, "Let users customize their links."

### The first attempt found a real defect

In the first real run, **intake** silently chose one meaning (custom aliases, because the service docs list aliases
as planned work) and the **ambiguity check**, seeing only the narrowed spec, asked nothing. The run was safe-stopped
and rolled back. The fix (PR #14):

- intake must declare every interpretation it chose, marked `stated`, `clarified` or `inferred`; repository hints
  show what is *possible*, not what was *asked*, so a scope chosen from them is `inferred`;
- the output schema **requires** that list, so an intake that omits it fails validation and is retried (enforced in
  code, not just requested in the prompt);
- the ambiguity check compares the **raw requirement** with the spec and asks about every inferred scope choice
  before checking behaviour.

### Clarification (human answers)

With the fix, intake marked its "custom alias" reading as **`inferred`** and listed the alternatives it rejected:
editing the destination, expiry, custom domains and metadata. The ambiguity check asked about scope first. The first
re-run, `c590b0cd`, asked three questions. It was rolled back by a provider usage limit after the answers. The
successful run, `96c84531`, asked seven. The answers:

1. **Scope:** only custom aliases (the creator chooses the short code). The "No custom aliases" restriction in
   `service/REQUIREMENTS.md` is lifted. Changing destinations, custom domains, expiry and metadata are out of scope.
2. **When:** only at creation, as an optional `alias` on `POST /api/v1/links`. Links stay immutable, with no update
   endpoint. Without an alias, a random code is generated as today.
3. **Format:** letters, digits, `-` and `_`, 3–32 characters, starting and ending with a letter or digit. The
   redirect route is widened.
4. **Case:** case-sensitive like generated codes. Only the reserved-word check ignores case.
5. **Taken alias:** `409 Conflict` ProblemDetail, with no silent fallback to a random code.
6. **Reserved words:** `api`, `actuator`, `swagger-ui`, `swagger`, `v3`, `health`, `error`, `admin`, compared
   case-insensitively, `400`. There's no offensive-word or brand blocklist; this is documented as a limitation.
7. **Who:** first come, first served, under the existing per-IP rate limit. There's no auth or ownership; alias
   squatting is documented as a known limitation.

The answers became `clarifications v1`. The ambiguity check re-ran as `ambiguity-report v2` in generation 2, with no
further questions, and the run continued.

### Validation and result

- **impact-analysis**: `security=true`, `schemaMigration=false` and `newDependency=false`. Security because the
  alias is a new untrusted input that becomes a public path, and the redirect route widens. No migration because
  `url_mapping.short_code VARCHAR(32)` and its `UNIQUE` constraint already fit; V1 even notes the column was sized for
  future aliases.
- **design-approval** opened because of the security flag, and a human approved design-doc v1 (generation 2) as it
  was. The design:
  - `AliasValidator`: regex `^[0-9A-Za-z][0-9A-Za-z_-]{1,30}[0-9A-Za-z]$`, length checked first, reserved words
    compared with `Locale.ROOT`;
  - `InvalidAliasException` (400) and `AliasTakenException` (409);
  - the 409 comes from the database unique constraint on a single `saveAndFlush`, not a check before inserting, so
    two concurrent claims give exactly one 201 and one 409;
  - the redirect pattern `[0-9A-Za-z_-]{1,32}`;
  - no change to the cache, analytics or `common/`.
- PR [#17](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/17): 17 files, +924/−25, **all under
  `service/**`**. The policy scan was clean.
- Main code: the new `AliasValidator`, `InvalidAliasException` and `AliasTakenException`. `CreateLinkRequest`,
  `LinkService`, `LinkController`, `RedirectController` and `LinkApiExamples` changed.
- Tests added:
  - `AliasValidatorTest`, parameterized: valid aliases, invalid characters, length and first/last character,
    reserved words in any case including under the Turkish locale, and look-alikes that are not reserved.
  - `CustomAliasIT`: 201 with an alias, 409 for a taken alias with the original unchanged, a concurrent race, 400 for
    invalid or reserved aliases with nothing saved, redirects for `-`/`_` aliases, case sensitivity, an explicit
    `null`, and existing routes such as `/swagger-ui.html` still routing correctly.
  - Additions to `LinkServiceTest`, `OpenApiDocsIT` and `RateLimitIT`.
- Docs: `service/CLAUDE.md`, `REQUIREMENTS.md`, `docs/DECISIONS.md` and `README.md`.
- Validation gate: `./mvnw verify` green on the merged commit (BUILD SUCCESS, 0 failures). CI: green on both modules.
- Risk summary: **medium**, because of the security flag. The checklist leaves three items for a human:
  - confirm that the clarified alias rules, not the intake spec's letters-and-digits-only rule, are the contract
    (see the limitation on re-planning from ambiguity-check in the engineering summary);
  - product or security owner sign-off on alias squatting, misleading or offensive names, and a rate limit that
    applies per instance only;
  - a post-deploy smoke test.
- Final approval: approved by the human, but it hit the same `gh` stderr bug as Scenario 1 (500, PR left as a
  draft). PR #17 was marked ready by hand; fixed in #19.
- Run `96c84531`: **1 re-plan** (the clarification answers), **0 retries**, 9 of 60 agent calls. It took about 21.5
  minutes: 618 s of run time plus 671 s waiting for humans. Agent cost was about $5.08.
- Evidence: [`scenario3-aliases-run-report.md`](scenarios/evidence/scenario3-aliases-run-report.md),
  [`scenario3-aliases-audit.json`](scenarios/evidence/scenario3-aliases-audit.json) (155 events, chain verified).

---

## Runs that failed, and why they are kept

| Run | What happened | What it shows |
|---|---|---|
| `d386e186` (QR code, first attempt) | The Claude Code usage limit was hit during `tests`; three attempts failed, retries were exhausted and the orchestrator **rolled back every finished stage**, leaving no branch, worktree or PR behind. | Bounded retries and rollback under a real failure. It also exposed limitation 1 in the engineering summary: provider limits should pause a run, not consume retries. Evidence: `scenarios/evidence/run-failure-rollback-*`. |
| `84f48dd5` (ambiguous, first attempt) | Intake silently narrowed the scope; safe-stopped by a human. | Safe-stop, and the defect fixed in PR #14. |
| `1cc0631b` (expiry) and `c590b0cd` (ambiguous), earlier attempts | Both paused for clarification and were answered; `1cc0631b` was also rejected at design approval and re-planned to generation 3. Then a second usage-limit hit exhausted retries, and both **rolled back**. | The same rollback path, plus re-planning by clarification and by rejection. The scenarios were re-run. Evidence: `scenarios/evidence/run-brownfield-replan-usage-limit*`, `scenarios/evidence/run-ambiguous-usage-limit-rollback*`. |
