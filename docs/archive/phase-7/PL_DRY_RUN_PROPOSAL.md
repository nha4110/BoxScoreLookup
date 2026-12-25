# Premier League 2026/27 Bounded Dry-Run Proposal (Gate 5.1)

> **STATUS: PROPOSAL ONLY — NO PROVIDER REQUEST OR FIXTURE IMPORT HAS BEEN EXECUTED.**

## 1. Verdict

**`PASS`** — The existing importer (`ManualFixtureImportRunner` + `FixtureImportService`) is safe, bounded, and ready to execute a single-request, date-bounded Premier League dry-run against the verified canonical catalogue.

## 2. Current Canonical Database Baseline

- **Supabase project:** `hjtpukoshoykqcjrsvgz` (`postgres`, PostgreSQL `17.12`, schema v4)
- **Competition:** `PL` (Provider ID `2021`)
- **Season:** `2026/27` (Provider ID `2502`, `2026-08-21` to `2027-05-30`, `is_current=true`)
- **Teams:** `20` canonical `TEAM` entities, `20` `catalog.teams` rows, `20` `integration.entity_refs` rows (`FOOTBALL_DATA_ORG`)
- **Event tables:** `events.sport_events=0`, `events.event_participants=0`, `integration.event_refs=0`
- **Rate limiter log:** `ops.provider_request_log=1` (from Gate 4 evidence acquisition)

## 3. Exact Importer Execution Path

1. `ManualFixtureImportRunner` (active only with `@Profile("worker")` and `--ingestion.manual.enabled=true`)
2. `FixtureImportService.execute(ImportRequest)`
3. `FixturePersistenceRepository.resolveScope(...)` — resolves `FOOTBALL_DATA_ORG`, `PL` (`2021`), and `2502` (`2026-08-21`..`2027-05-30`), clamping `dateFrom`/`dateTo` to season dates
4. `FootballDataClient.getCompetitionMatches("PL", dateFrom, dateTo, onUpstreamAttempt)` → `FootballDataRateLimiter.acquire()` (commits 1 row to `ops.provider_request_log`) → HTTP `GET`
5. `FootballDataParser.parseCompetitionMatches(json)`
6. `FixturePersistenceRepository.resolveFixture(scope, match)` — validates competition/season IDs, date range, and resolves both teams via `integration.entity_refs` (`TEAM` in `football`)
7. `FixturePersistenceService.preview(fixture)` (when `dryRun=true`) — classifies `INSERTED`, `UPDATED`, `UNCHANGED`, or `CONFLICT` without writing any fixture/event/catalogue rows

## 4. Provider Endpoint and Request Parameters

- **Method & URL:** `GET https://api.football-data.org/v4/competitions/PL/matches?dateFrom=YYYY-MM-DD&dateTo=YYYY-MM-DD`
- **Auth header:** `X-Auth-Token` (from `FOOTBALL_API_KEY`)
- **Pagination:** None; single date-bounded batch

## 5. Rate Limiter and Retry Behavior

- Every upstream attempt acquires `FootballDataRateLimiter` (8 admissions / rolling 60s, advisory lock `0x464F4F5442414C44L`) and commits 1 row to `ops.provider_request_log`.
- `FixtureImportService` allows at most `1` transient retry (250 ms delay) for network/HTTP 5xx, **only if** `maxRequests > 1`. Setting `maxRequests=1` guarantees **at most 1 HTTP attempt and 1 limiter admission**.

## 6. Season and Team Resolution Assessment

- Resolves `PL` (`2021`) and season `2502` (`2026-08-21`..`2027-05-30`) via `integration.competition_refs` and `integration.season_refs`.
- Resolves both home and away teams via `integration.entity_refs` (`entity_type='TEAM'`, `sport='football'`).
- Never auto-creates teams; any unresolved team causes that fixture to be skipped and reported.

## 7. Dry-Run Side Effects

- **Writes:** `ops.provider_request_log` (`1` reservation row per upstream attempt).
- **No writes:** `catalog.*`, `events.*`, `integration.competition_refs`, `integration.season_refs`, `integration.entity_refs`, `integration.event_refs`.

## 8. Recommended Date Range

- **Recommended initial dry-run window:** `2026-08-21` to `2026-08-31` (opening ~10 days of the `2026/27` season).
- Keeps the fixture batch small (well below `maxFixtures=100`) while exercising the full provider request, parser, season/date clamping, and 20-team resolution path.

## 9. Exact Configuration Names and Values

- `--spring-boot.run.profiles=worker`
- `--ingestion.manual.enabled=true`
- `--ingestion.manual.competition=PL`
- `--ingestion.manual.season=2502`
- `--ingestion.manual.date-from=2026-08-21`
- `--ingestion.manual.date-to=2026-08-31`
- `--ingestion.manual.dry-run=true`
- `--ingestion.manual.max-requests=1`
- `--ingestion.manual.max-fixtures=100`

## 10. Expected Result Fields

`ImportSummary` logs: `mode=DRY_RUN`, `providerRequests`, `avoidedRequests`, `examined`, `inserted` (would-insert count), `updated`, `unchanged`, `skipped`, `failures`, `fixtureTransactions=0`.

## 11. Failure and Limit Behavior

- If `matches.size() > maxFixtures`, the run aborts with a failure message and persists nothing (no silent truncation).
- If `maxRequests=1`, no retry is attempted on failure.

## 12. Read-Only Verification Plan (Post-Dry-Run)

Under `TRANSACTION_READ_ONLY=on`:
- Confirm `events.sport_events=0`, `events.event_participants=0`, `integration.event_refs=0`.
- Confirm `catalog.seasons=1`, `catalog.teams=20`, `integration.entity_refs=20`.
- Confirm `ops.provider_request_log` increased by `1`.

## 13. Risks and Unresolved Questions

- Exact fixture count in `2026-08-21`..`2026-08-31` is unknown until the dry-run calls Football-Data.org.
- Dry-run consumes `1` Football-Data.org API request and commits `1` `ops.provider_request_log` row.

## 14. Execution Statement

**No provider request or fixture import has been executed.**

## 15. Owner Approval Required

Explicit owner approval to run the single-request (`max-requests=1`) `PL` dry-run for `2026-08-21` to `2026-08-31` (acknowledging 1 Football-Data.org request and 1 `ops.provider_request_log` reservation).
