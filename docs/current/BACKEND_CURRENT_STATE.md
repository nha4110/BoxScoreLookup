# Backend Current State

- **Repository:** `D:\GitHub\BoxScoreLookup` (branch: `Backend`)
- **Stack:** Java 21, Maven 3.9.16, Spring Boot 3.5.7, PostgreSQL 17.12 (Supabase), Testcontainers (`postgres:17-alpine`)
- **Provider:** Football-Data.org v4 (`FOOTBALL_DATA_ORG`, `https://api.football-data.org/v4`)

## Architecture

```text
Next.js Frontend (Vercel)
        |
        v
Spring Boot Backend API (Render)
        |
        v
Supabase PostgreSQL (Schema v4)
```

Provider ingestion runs on the backend worker side (manual/isolated profile), never in Vercel.

## Main Components

- `com.boxscore.backend.catalog` — `CatalogBootstrap`, `CatalogBootstrapRepository`, `SeasonLabelGenerator`
- `com.boxscore.backend.database` — `DatabasePreflightRunner`, `DatabasePreflightService`, `DatabaseReadinessService`
- `com.boxscore.backend.provider.footballdata` — `FootballDataClient`, parser/normalizer, error handler, shared PostgreSQL rate limiter
- `com.boxscore.backend.sync.fixture` — `FixtureImportService`, `FixturePersistenceRepository`, `FixturePersistenceService`, status mapper
- `com.boxscore.backend.sync.runtime` — `ManualFixtureImportRunner`, `WorkerSchedulingConfiguration`

## Verified Status (as of 2026-12-25)

- **Schema v4:** Implemented in `schema_v4.sql`; verified online on Supabase project `hjtpukoshoykqcjrsvgz`.
- **Canonical catalogue:** Reconciled online (`1` provider, `1` sport, `5` competitions, `5` competition refs).
- **Read-only preflight:** `PASS` (`readOnlyEnforced=true`, `expectedSchemaVersion=4`, `blockers=[]`, `inconclusive=[]`).
- **Gate 2 acceptance suite (`-Pgate2-acceptance test`):** `119` run, `0` failed, `0` errors, `0` skipped.
- **`DatabasePreflightIntegrationTest`:** `23` run, `0` failed, `0` errors, `0` skipped.

## Known Limitations & Current Blockers

- `catalog.seasons`, `integration.season_refs`, `catalog.sport_entities`, `catalog.teams`, and `integration.entity_refs` are empty online.
- The fixture importer does **not** automatically bootstrap seasons or teams.
- Backup/snapshot recovery evidence on Supabase is **UNVERIFIED**.
- No fixture import has been executed; no automatic ingestion schedule is active.
