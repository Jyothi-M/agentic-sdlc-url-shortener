# Run evidence

Each run has two files, both exported from the orchestrator API:

- **`*-run-report.md`** is the Markdown run report from `GET /api/v1/runs/{id}/report`. It has the DAG, the stage
  table, the decisions and lineage, approvals and clarifications, policy findings, metrics and clean-up.
- **`*-audit.json`** is the complete hash-chained audit trail from `GET /api/v1/runs/{id}/audit`.

## Audit chain verification

Each chain was checked with `GET /api/v1/runs/{id}/audit/verify` on 2026-12-04, after every run had finished:

| Files | Run | Final state | `valid` | Events | Head hash |
|---|---|---|---|---|---|
| `scenario1-qr-*` | `d48e00db-dd31-4030-ac8f-d944f6f9a47d` | SUCCEEDED | true | 130 | `519d63adec571f60…` |
| `scenario2-expiry-*` | `855e2d60-76c8-4f59-9ced-147f7db2ecb0` | SUCCEEDED | true | 184 | `edf5db2403dcf2c8…` |
| `scenario3-aliases-*` | `96c84531-71d2-40e6-a90c-1877891ad49b` | SUCCEEDED | true | 155 | `c74a6ad332958790…` |
| `run-failure-rollback-*` | `d386e186-6689-4122-b9dd-5477ff87fc83` | FAILED, rolled back | true | 111 | `ab5aca4d5fe64327…` |
| `run-ambiguous-usage-limit-rollback*` | `c590b0cd-b49c-4173-b319-4e42a0414c20` | FAILED, rolled back | true | 141 | `305f3ccdbeee5ece…` |
| `run-brownfield-replan-usage-limit*` | `1cc0631b-2812-4fb5-a231-c98f82a5f987` | FAILED, rolled back | true | 107 | `f5d952c6e8b54404…` |

The event count in each `*-audit.json` file matches the count in the table. To re-check a run against a live
orchestrator, call `GET /api/v1/runs/{id}/audit/verify` or use the dashboard's **Verify chain** button.
