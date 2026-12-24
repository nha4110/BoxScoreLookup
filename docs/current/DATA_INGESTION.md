# Data Ingestion

## Pipeline

```text
Football-Data.org v4
  → FootballDataClient
  → shared PostgreSQL rate limiter (ops.provider_request_log)
  → parser / normalizer
  → provider-reference resolution
  → per-fixture REQUIRES_NEW PostgreSQL transaction
```

## Bounds & Safety Controls

- **One competition per run** (`PL`, `PD`, `BL1`, `SA`, `FL1`; International Friendlies rejected).
- **One season per run** (must already exist in `catalog.seasons` + `integration.season_refs`).
- **Request cap:** default `1`, max `8` per run.
- **Fixture cap:** default `100`, max `500` per run; over-limit batches persist nothing.
- **Rate limit:** 8 admissions per rolling 60 seconds via `ops.provider_request_log`.
- **Disabled by default:** requires `--profile=worker` and `--ingestion.manual.enabled=true`. No automatic schedule is active.

## Tables Read vs Written

- **Read-only:** `integration.providers`, `catalog.sports`, `catalog.competitions`, `integration.competition_refs`, `catalog.seasons`, `integration.season_refs`, `catalog.sport_entities`, `catalog.teams`, `integration.entity_refs`.
- **Written on actual import:** `events.sport_events`, `events.event_participants`, `integration.event_refs`.
- **Written on every upstream attempt (including dry-run):** `ops.provider_request_log` (one durable reservation per attempt).

## Dry-Run, Transactions & Failure Handling

- **Dry-run is NOT write-free:** it calls Football-Data.org and commits one `ops.provider_request_log` reservation per attempt, while making zero fixture/event/catalogue writes.
- **Per-fixture transactions:** each valid fixture commits in its own `REQUIRES_NEW` transaction with a per-event advisory lock. Earlier committed fixtures stay committed if a later fixture fails; rerunning the same bounded scope is idempotent.
- **Missing teams/seasons:** never auto-created. Unresolved teams are skipped and reported.

See [MANUAL_FIXTURE_INGESTION.md](../guides/MANUAL_FIXTURE_INGESTION.md) for exact command syntax.
