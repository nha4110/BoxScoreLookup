# 10 — Implementation Roadmap and Decisions

This is an ordered blueprint, not implementation authorization. Several steps are blocked by missing V4 SQL and unknown provider entitlements.

## Ordered phases

1. Evidence and scope: provide V4 SQL/migrations (secrets removed); confirm Vercel deployed commit, Render service config, provider plan/competition access, live-data need and historical depth.
2. Schema audit: inspect all tables, constraints, indexes, RLS policies/grants and intended roles. Validate provider mappings, nullable scores, historical snapshots, and resumable ops state. Decide minimal V4 corrections before any migration.
3. Contract and canonical model: approve canonical IDs, provider mappings, competition/season scope, time/status/score semantics, event/statistic scope and data quality classes.
4. Provider adapter foundation: add typed parsing and normalization tests for captured/mock v4 payloads; no live credentials needed in ordinary tests.
5. Persistence/reliability: add unique mappings, bounded transactional upserts, job/run/checkpoint/coverage records, quality issue recording, lease/lock and quota-aware retry policy.
6. Backfill pilot: run one approved competition/season in a non-production scope, page/checkpoint, compare requested/fetched/validated/persisted counts, inject restart/retry scenarios, reconcile.
7. Incremental jobs: add upcoming/recently completed, metadata and standings snapshot jobs at approved rate; live job only if plan/freshness warrants it.
8. Spring DB reads: map existing /api/football/** routes to DB-backed DTOs, add endpoint/security/pagination/cache tests and maintain compatible response shape.
9. Frontend rollout: correct Render URL/secret configuration, validate server-only boundary, route to DB-backed Spring endpoints, monitor and preserve rollback option.
10. Multi-provider/sport: add a second adapter only after canonical model proves provider ID mapping and sport-specific extension design.

## Minimum test plan

- Provider fixture parsing and unknown enum/null handling.
- Mapping resolution: known, new, duplicate, ambiguous and unresolved IDs.
- Validation for timestamps, statuses, participants, scores and standings relationships.
- Idempotent upsert and provider correction handling.
- Pagination completeness and exclusive dateTo behavior.
- Quota headers, 429, retry bounds, 5xx and timeout.
- Crash after fetch/before write, during chunk, after commit/before checkpoint; safe resume.
- Concurrent claim/lease expiry and two job definitions targeting overlapping scope.
- Database constraints/RLS under actual runtime roles.
- Spring endpoint contract and authorization; cache keys vary by query scope.
- Frontend response compatibility, local date/UTC boundary, empty/stale/error UI.
- End-to-end provider mock → normalization → DB → Spring → Next fixture/standings/team views.

## Decisions requiring approval

- Which competitions/seasons to enable initially and what historical depth is required.
- Which provider plan/data points are available; whether live scores, scorers, lineups, events or stats are product scope.
- Whether historical standings progression starts only from first captured snapshot or can be sourced historically.
- Whether to store provider payloads or only normalized fields; retention/rights.
- Canonical entity merge policy across providers.
- RLS and role strategy for Spring vs worker; no service credential should be exposed to browser.
- Sync freshness targets, rate budget, Render Cron vs always-on worker, job duration and compute budget.
- Whether charts can show partial historical data and how completeness is communicated.
- Production rollout and fallback policy when Supabase is stale/unavailable.

## Risks and blockers

- V4 SQL absent: actual 41-table design cannot be audited and schema compatibility is unknown.
- Backend currently has no DB connection or tests; target architecture is not implemented.
- origin/main uses a legacy Fly fallback URL and hard-coded secret fallback in server loaders; correct before relying on Render/Vercel production behavior.
- Provider account plan and competition/historical entitlements unknown.
- Team history limits may make current analytics incomplete; API response count/pagination must be checked.
- Current /api/health consumes provider calls and is unsuitable as a frequent dependency-free liveness probe.

## Verdict

The current code is a compact proxy and frontend, not yet a database-backed pipeline. The intended architecture is reasonable, but do not approve V4 implementation yet. First obtain the V4 SQL and confirm provider coverage, deployed frontend revision, product history/live requirements and access-role policy. Then complete exact schema audit and approve the canonical model before migrations or worker work.
