# 07 — Synchronization Architecture

## Target flow

~~~mermaid
sequenceDiagram
  participant Scheduler as Render Cron / operator trigger
  participant Worker as Independent sync process
  participant Ops as Supabase ops state
  participant Provider as Football-Data.org
  participant DB as Supabase canonical data
  participant API as Spring read API
  participant Web as Next.js
  Scheduler->>Worker: Start bounded job type/scope
  Worker->>Ops: Claim job/run with lease; load checkpoint
  Worker->>Provider: Request page/chunk within shared rate budget
  Provider-->>Worker: Response + pagination/quota headers
  Worker->>Worker: Parse, validate, resolve IDs, normalize
  Worker->>DB: Upsert canonical records + mappings in bounded transaction
  Worker->>Ops: Record counts/issues/checkpoint/coverage
  Worker->>Provider: Continue next page/chunk
  Worker->>Ops: Mark succeeded/partial/failed with summary
  Web->>API: Read application resource
  API->>DB: Query normalized data
  DB-->>API: Result + freshness metadata
  API-->>Web: Stable response DTO
~~~

## Job lifecycle

1. Scheduler starts a bounded command with job type, provider and scope; web traffic never starts sync.
2. Worker claims a job using a database lock/lease with expiration and heartbeat. Render Cron’s single-run guarantee only covers one Cron service; database locking also protects manual triggers and other workers.
3. Create run record; persist requested scope and checkpoint before provider traffic.
4. Request pages using provider bounds; record status, duration, quota headers and safe request metadata (never token/header values).
5. Parse and validate response. Resolve canonical references; record item-level issues for unresolved/invalid data.
6. Write bounded chunks transactionally. Unique provider mapping constraints make retries idempotent. Commit data and checkpoint together where feasible.
7. Continue from next offset/date partition. Keep job partial if any expected scope is missing, even if other chunks succeed.
8. On transient error, bounded exponential backoff with jitter; honor reset/retry headers if documented/present. Do not retry permanent 4xx blindly.
9. On restart, reclaim expired lease and resume last committed checkpoint. Re-running a chunk is safe due to upserts/unique constraints.
10. Reconciliation compares requested pages/result-set counts, fetched/validated/persisted counts and known scope. Distinguish complete empty result from request failure.

## Ops table usage (conditional on actual V4 definitions)

The task names these intended tables, but their existence/columns/constraints are unverified because V4 SQL is absent:

- ops.sync_jobs: durable job definition, schedule/parameters, enabled state, next run/priority.
- ops.sync_runs: one execution, timestamps, status, lease owner/expiry, totals and terminal summary.
- ops.sync_run_items: per competition/season/resource/chunk status and counts.
- ops.sync_checkpoints: cursor/offset/date window last committed; advance only with committed data.
- ops.sync_coverage: expected vs imported scope and last-success freshness.
- ops.data_quality_issues: classified issue, resource/provider identity, safe diagnostic, resolution state.
- ops.provider_request_log: endpoint template, request scope, status, duration, quota counters, retry count; exclude credential values and query secrets.

Use database constraints and lease/transaction rules; do not assume these tables already enforce them.

## Render process selection

A Render Cron Job is the provisional choice for bounded periodic tasks/backfill chunks. It runs independently, has execution history, and Render documents single active run per Cron service and a 12-hour maximum. A persistent Background Worker is appropriate only if continuous queue consumption or much more frequent work warrants always-on compute. Do not put scheduling in Spring web process. Current deployment repo has fly.toml, not Render worker/Cron config, so actual setup is unknown.
