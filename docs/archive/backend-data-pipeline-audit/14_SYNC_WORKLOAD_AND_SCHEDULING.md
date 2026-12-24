# 14 — Sync Workload and Scheduling

## Current workload: no database synchronization exists

The active backend is a synchronous proxy. A request to a football endpoint makes an outbound Football-Data.org call and relays its response. No database, sync job, queue, scheduler, worker, checkpoint, cache, reconciliation process, or monitoring/alerting path exists in the active source. No V4 DDL is available to verify the proposed `ops.*` tables mentioned in earlier design documents.

The frontend in `origin/main` triggers current provider requests indirectly through Spring on user/page requests. It has Next.js cache/revalidation settings, but that is not a durable ingestion schedule or authoritative freshness record. A Render Cron service is not configured in this repository; only `fly.toml` is present. Deployment state on Render must be checked in its dashboard.

## Workload categories to estimate

Do not set schedule frequencies until actual provider and product requirements are known. Separate the workload into:

- **Catalogue/reference refresh:** competition, season, team and provider identity changes; generally lower frequency.
- **Historical backfill:** bounded season/date/page chunks, resumable and rate-limited. Estimate pages per competition/season and provider calls per chunk before scheduling.
- **Upcoming fixtures and results:** periodic match-list refresh bounded to subscribed competitions/date windows.
- **Live match refresh:** only if the product requires it and the provider plan/licence supports it; this can dominate request budget.
- **Standings:** refresh after relevant matches or at a deliberately chosen interval; account for groups/table type and completed-season retention.
- **Reconciliation/quality checks:** compare expected scope, fetched pages, accepted rows and persisted rows; identify stale coverage and unresolved mappings.

Current UI evidence points to six homepage competition standings requests, fixture date windows, match detail lookups and team profile/history requests, but it does not establish audience volume, cache hit rates, season depth or provider account quota. A budget needs those inputs plus pagination counts, schedule frequency, retry behavior and any other services using the same key.

## Proposed execution model

Use a bounded worker command separate from the Spring web request path. A simple first deployment can be a Render Cron Job that launches a container command and exits when the bounded sync completes. A long-running Background Worker is justified only if measured workload needs continuous queue processing or sub-cron cadence. Do not schedule jobs inside each web-service replica; horizontal replicas could duplicate work and couple ingestion failure to read traffic.

Each unit of work should have an idempotent key (provider, resource, competition/season or date partition, page/cursor), bounded transaction, durable run status and checkpoint. Advance a checkpoint only after the corresponding data chunk commits. Make duplicate triggers safe with a database lease/advisory-lock or row-claim design verified against actual schema and connection mode. Retries should be bounded, classify transient vs permanent failures, respect provider quota/reset information when documented, and never log the token. A restart should resume from last committed work. Terminal states should distinguish complete, partial, empty-success and failed.

Track job start/end/duration, scope, attempted/succeeded/failed partitions, pages, fetched/normalized/upserted counts, quota remaining/reset where returned, retries, checkpoint, data freshness and quality issues. Alert on repeated failure, missed freshness objective, quota exhaustion, incomplete expected scope or stalled lease. Exact storage location and schema for these signals is blocked on V4 verification.

## Render constraints and choice

Render's current Cron documentation says one run of a given Cron service is active at a time; the next scheduled run is delayed while that run is active, and a run is stopped after 12 hours. The single-run guarantee is per Cron service, so it does not replace a database lock against manual triggers, another Cron service, or another worker. Cron uses UTC schedules; its Docker job uses the image startup command unless a custom Docker command is configured. The current Dockerfile startup command starts Spring web, so a sync Cron service needs a verified way to invoke a dedicated bounded command before it can reuse that image. No such command currently exists. Cron services cannot use persistent disks; durable checkpoints belong in the database or another verified durable store.

Thus Cron is a candidate deployment mechanism, not ready-to-create current configuration. Before choosing it, estimate maximum chunk runtime below the platform limit, decide job command/container packaging, budget schedule overlap/delay, and verify pricing/availability in the current account. If jobs can exceed the run limit or need continuous work, use a worker/workflow design with explicit lease recovery.

## Inputs required for schedule selection

- Confirmed provider (current backend: Football-Data.org; brief says API-Football), account plan, competition coverage, quotas and terms.
- Competition/season list, historical depth, pagination size, desired refresh/freshness per data class and live-data requirement.
- Expected API calls per complete run, retries and shared use of the key.
- Supabase V4 contract, connection limits, locking/checkpoint capabilities and storage volume.
- Render service type, available plan, command/image arrangement, number of instances and deployment ownership.
- Whether manual sync triggers are required and who can invoke them.

## Reference

- [Render Cron Jobs](https://render.com/docs/cronjobs)
