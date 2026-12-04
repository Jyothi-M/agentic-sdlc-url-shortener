# The three scenarios

Each scenario is a real run of the orchestrator (`orchestrator/`) with **headless Claude Code agents** against
`service/`, from the baseline tag `v1.1-layer1`. Each shows decomposition, orchestration and validation, and ends in
a pull request that a human reviewed and that only a human can merge.

| # | Type | Requirement | What it demonstrates | Result |
|---|---|---|---|---|
| 1 | **Greenfield** (new feature) | QR codes for short links | New module and endpoint, new third-party dependency → high-impact design approval, parallel tests/docs/policy-scan, validation gate | PR [#15](https://github.com/Jyothi-M/agentic-sdlc-url-shortener/pull/15), CI green, approved, not merged |
| 2 | **Brownfield** (enhancement) | Links should be able to expire | Codebase reasoning across schema, entity, cache, redirect, API and docs; clarification; **human rejects the design with feedback → re-plan** | TODO(scenario 2): PR link |
| 3 | **Ambiguous** | "Let users customize their links." | The system **stops and asks** instead of guessing, records the human's answers as a new artifact version, and **re-plans** from the ambiguity check | TODO(scenario 3): PR link |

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
  risk summary and opened a draft PR. **final-approval** (human) marked it ready for review.

### Validation and result

- PR #15: 17 files, **all under `service/**`** (allowed-paths policy held); the new dependency was declared in the
  impact report and passed the policy scan.
- Tests added: `LinkQrIT` (endpoint, sizes, 404, 400 under `Accept: image/png`, no click recorded), `QrCodeGeneratorTest`
  (decodes every size with ZXing), `ShortUrlsTest`, OpenAPI and rate-limit coverage.
- The agent's own risk summary rated it **medium** and left items for a human: the ZXing license and vulnerability
  check, the endpoint having no rate limit (the 1024 px cap is the only abuse control), and a manual phone scan.
- CI: green on both modules (the first attempt failed on a Maven Central `HTTP 429` before compiling and passed on
  re-run).

Evidence: TODO(evidence): `scenarios/evidence/scenario1-qr-run-report.md`, `scenario1-qr-audit.json`.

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

TODO(scenario 2): from the impact report: impacted modules (entity, `LinkTarget`, `LinkLookup`/cache, redirect
controller, create API, analytics publishing, docs), `schemaMigration` flag, and why.

### Orchestration: reject with feedback → re-plan

The first design was **rejected by the human with feedback** (re-plan from design):

TODO(scenario 2): the feedback text actually sent, and what changed between design-doc v1 and v2 (the cache rule:
`expiresAt` in `LinkTarget`, per-entry TTL of min(24 h, time to expiry), versioned key prefix, expiry checked after a
cache read, injected `Clock`).

The rejection created a new artifact version; `design` and everything after it were invalidated and re-ran as a new
generation, while `intake` to `impact-analysis` kept their results. The revised design was approved.

### Validation and result

TODO(scenario 2): PR link, files changed, tests added, validation result, CI, risk summary, retries/re-plans,
duration and cost from the run report.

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

The re-run stopped with three questions. The answers:

1. Scope: only custom aliases (the creator chooses the short code). Changing destinations, expiry, custom domains and
   metadata are out of scope.
2. An alias is set only at creation (optional `alias` on `POST /api/v1/links`); links stay immutable; one alias per
   link; a taken alias returns `409 Conflict`.
3. Letters, digits, `-` and `_`, length 3–32, starting and ending with a letter or digit, case-sensitive; the redirect
   path pattern is widened; reserved words (`api`, `actuator`, `swagger-ui`, `v3`, `health`, `error`) are rejected
   with `400`.

The answers became `clarifications v1`; the ambiguity check re-ran (`ambiguity-report v2`, generation 2) and the run
continued with a precise spec.

### Validation and result

TODO(scenario 3): design approval, PR link, files changed, tests added (conflict, reserved words, pattern), validation
result, CI, risk summary, re-plans, duration and cost.

---

## Runs that failed, and why they are kept

| Run | What happened | What it shows |
|---|---|---|
| `d386e186` (QR code, first attempt) | The Claude Code usage limit was hit during `tests`; three attempts failed, retries were exhausted and the orchestrator **rolled back every finished stage**, leaving no branch, worktree or PR behind. | Bounded retries and rollback under a real failure. It also exposed limitation 1 in the engineering summary: provider limits should pause a run, not consume retries. Evidence: `scenarios/evidence/run-failure-rollback-*`. |
| `84f48dd5` (ambiguous, first attempt) | Intake silently narrowed the scope; safe-stopped by a human. | Safe-stop, and the defect fixed in PR #14. |
| Scenario 2 and 3 first runs | Rolled back after a second usage-limit hit. | The same rollback path; the scenarios were re-run. |
