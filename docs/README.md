# BoxScoreLookup Documentation

BoxScoreLookup uses a Next.js frontend, a Java 21 / Spring Boot 3.5.7 backend, Supabase PostgreSQL (schema version 4), and Football-Data.org v4 (`FOOTBALL_DATA_ORG`).

> **Precedence:** Documents in `docs/current/` are the authoritative source of truth for the current implementation. Files under `docs/archive/` are preserved historical evidence and must not override `docs/current/`.

## Start Here (New Sessions)

1. [BACKEND_CURRENT_STATE.md](current/BACKEND_CURRENT_STATE.md) — architecture, packages, verified status, and blockers.
2. [DATABASE_AND_SCHEMA.md](current/DATABASE_AND_SCHEMA.md) — schema v4, canonical catalogue, and online audit state.
3. [DATA_INGESTION.md](current/DATA_INGESTION.md) — provider pipeline, rate limiter, bounds, and transaction behavior.
4. [DEPLOYMENT_AND_ENVIRONMENT.md](current/DEPLOYMENT_AND_ENVIRONMENT.md) — environment variable names, security boundaries, and Docker/deployment expectations.
5. [NEXT_STEPS.md](current/NEXT_STEPS.md) — completed milestones and outstanding work requiring approval.

## Operational Guides

- [MANUAL_FIXTURE_INGESTION.md](guides/MANUAL_FIXTURE_INGESTION.md) — step-by-step manual preflight, dry-run, and bounded fixture import guide.

## Historical Archive

- `archive/phase-6/` — Phase 6 architecture decision record.
- `archive/phase-7/` — Phase 7 Gate 1–4 verification reports and Gate 2 diagnostics status.
- `archive/proposals-and-audits/` — CI/CD proposal and environment variable audit.
- `archive/backend-data-pipeline-audit/` — original 16-document pipeline audit series.

## Documentation Maintenance Rules

1. Current implementation facts belong in `docs/current/`.
2. Operational procedures belong in `docs/guides/`.
3. Completed phase evidence belongs in `docs/archive/`.
4. Proposed features must be labeled `PROPOSED`; unverified claims must be labeled `UNVERIFIED`.
5. Update the authoritative document in `docs/current/` when implementation changes.
6. Do not add new root-level phase reports for small tasks.
7. Never store secrets, credentials, or complete JDBC URLs in documentation.
