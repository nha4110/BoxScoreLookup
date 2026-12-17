# 16 — Final Implementation Specification and Readiness

## Executive decision

**Verdict: NOT READY to implement the V4-backed synchronization pipeline or change production reads.** Safe preparatory implementation (isolated parsing tests and a non-persistent provider adapter spike) could be scoped separately, but database-dependent code, schema migration, grants, and scheduled production sync are blocked. The schema contract, provider identity/entitlements, runtime connection/role design, and deployment facts are not verified.

The current backend remains a pass-through proxy, not a database-backed pipeline. The six earlier audit documents describe a useful target model, but docs 05–10 are proposals/conditional where V4 tables or worker operations are involved. Do not treat illustrative `ops.*` names or canonical field maps as existing schema.

## Verified current-state contract

- Active code branch: `Backend` at the inspected checkout. Frontend evidence comes from local `origin/main`; deployed Vercel code may differ.
- Backend stack: Spring Boot 3.5.7, Java 21, web starter; no PostgreSQL driver, JDBC starter, JPA, Supabase client, migration tool, datasource or repository in `pom.xml`/source.
- Provider code: Football-Data.org v4 fixed URL, `FOOTBALL_API_KEY` sent as `X-Auth-Token`. The supplied Phase 2 context names API-Football, which conflicts with code and must be resolved.
- Frontend on `origin/main`: server loaders call Spring and send `X-Backend-Secret`; fallback code includes a hard-coded secret and legacy Fly URL. These source-level hazards require a separate approved code task before dependable production use.
- Database: no V4 DDL/migration/snapshot/metadata in checkout and no DB connection was made during this audit. The 41-table/five-schema assertion is unverified.
- Sync: no worker, schedule, checkpoint, cache, retry or reconciliation mechanism exists in active backend.
- Deployment: local repository has Fly config and Dockerfile, but no Render service/Cron config. Actual Vercel/Render/Supabase configuration is unverified.
- Local untracked npm manifests list Supabase JS packages, but tracked `origin/main` manifest does not; no source imports them. Origin and intended deployment significance unknown.

## Implementation decision and sequence

### Gate 0 — evidence and product/provider decisions

1. Provide V4 SQL/migrations or read-only catalog results requested in `12_VERIFIED_V4_SCHEMA_CONTRACT.md`.
2. Confirm whether the production provider is Football-Data.org, API-Football, or both. If both, assign authority, identity mappings and conflict rules per resource.
3. Confirm plan entitlements, competition/season/history scope, pagination, detailed data needs, live-data requirement, quota limits and terms.
4. Confirm required user-visible freshness by resource and historical coverage expectations; distinguish current standings from historical snapshots.
5. Confirm deployed Render/Vercel commits and environment-variable presence/scope without disclosing values; confirm Render port and DB network mode.

### Gate 1 — schema and security contract

1. Replace the unverified/logical maps with exact table/column/type/constraint/index/trigger/policy/grant evidence.
2. Map every UI field and sync checkpoint to verified DB objects; identify missing requirements without silently inventing columns/tables.
3. Approve migration ownership, read API role, sync writer role, grants, RLS behavior, connection mode, TLS and pool limits.
4. Decide whether the V4 schema needs changes. Any DDL belongs in a reviewed migration proposal and is outside this investigation.

### Gate 2 — implementation and verification plan

After gates 0–1, implement a separate Spring JDBC persistence layer, provider-specific adapters, explicit normalization and source identity mapping, idempotent bounded upserts, read DTOs, and migration integration. Separate web read access from ingestion writes where deployment permits. Add tests for provider fixtures, null/unknown values, idempotency, transaction rollback, duplicate triggers, page/checkpoint recovery, role/RLS behavior, and frontend contract compatibility. Establish a staging DB and deploy rehearsal before any production writer is enabled.

Then introduce a bounded worker command and schedule only after workload/quota/runtime estimates. Sync first into staging or shadow tables/reads; validate counts, freshness and error recovery; preserve the current provider proxy as an explicit rollback path until DB reads meet acceptance criteria. Rollout design must include a kill switch/disable mechanism and avoid duplicate writes on rollback.

### Acceptance criteria before production cutover

- Verified V4 schema and role/policy grants pass read-only contract review.
- Provider/account scope and quota budget are documented and meet feature requirements.
- Sync is repeatable/idempotent, resumes after interruption, records partial failures, and cannot advance checkpoint ahead of committed data.
- Data reconciliation proves expected competitions/seasons/date windows and handles valid empty results distinctly from failure.
- Read API returns the fields current UI consumes with explicit freshness/coverage and no provider credential dependency.
- Render worker command, schedule limits, DB network and environment scope are confirmed in staging.
- Vercel calls the intended Render URL; secret handling fails safely and no privileged token appears in browser bundles/logs.
- Observability, alerting, quota protection and rollback are exercised in a deployment rehearsal.

## Open implementation questions

1. Where is the authoritative V4 SQL/versioned migration source, and does it actually contain 41 tables across the named schemas?
2. Is API-Football an intended future migration, or is Football-Data.org still authoritative?
3. Which competitions/seasons and history depth must be complete, and is live data a requirement?
4. What are the DB role names, ownership, RLS policies, grants and connection details (shared only through a secure channel; never document passwords)?
5. What code revision is live on Vercel and Render, and are the known frontend fallback issues present there?
6. Should web reads and sync writes run as separate Render services, and what budget is available for schedules/always-on compute?

## Changes in this phase

This specification and its companion documents are investigation artifacts only. No application source, deployment settings, database schema/data, environment variables, or external provider API were changed or accessed. No deployment was triggered. No `.env` values were read.
