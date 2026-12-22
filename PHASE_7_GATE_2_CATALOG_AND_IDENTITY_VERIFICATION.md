# Phase 7 — Gate 2: Catalog and Identity Verification

## Result

**OPEN — PROVIDER, BOOTSTRAP, AND LOCAL SHARED REQUEST GOVERNANCE VERIFIED; PRODUCTION DATABASE PREFLIGHT REMAINS**

Account and authenticated API evidence establish access to all five approved competitions and their current-season IDs and dates. The provider did not supply season names; the application derives `2026/27` from dates. All 19 catalogue and 5 shared-limiter PostgreSQL 17/Testcontainers integration tests and all 66 tests in the full Maven suite passed with no skips. No production database was contacted and no production catalogue records were created.

Gate 2 remains open pending target-database identity/reference preflight and verification that production runtime roles can use the V4 request-log table for shared limiting. No production database or grants were inspected.

## A. Provider and account evidence

- Provider: Football-Data.org v4; internal code `FOOTBALL_DATA_ORG`; base URL `https://api.football-data.org/v4`.
- User-provided account settings page: Free plan; all five approved competitions listed as available. Advertised Free features include 12 competitions, 10 calls per minute, delayed scores/schedules, fixtures, and league tables.
- Authenticated API: `/competitions` and each of the five individual competition requests returned HTTP 200.
- Competition results: PL/2021 Premier League; PD/2014 Primera Division; BL1/2002 Bundesliga; SA/2019 Serie A; FL1/2015 Ligue 1.
- International Friendlies remains excluded.

Account settings evidence and API evidence are distinct. The account page supports entitlement; authenticated API responses establish access and return provider catalogue fields.

## B. Current-season evidence and labels

| Code | Provider competition ID | Provider season ID | Start date | End date | Provider season name | Application display label |
|---|---:|---:|---|---|---|---|
| PL | 2021 | 2502 | 2026-08-21 | 2027-05-30 | Not present in API response | `2026/27` |
| PD | 2014 | 2518 | 2026-08-16 | 2027-05-30 | Not present in API response | `2026/27` |
| BL1 | 2002 | 2522 | 2026-08-28 | 2027-05-22 | Not present in API response | `2026/27` |
| SA | 2019 | 2494 | 2026-08-23 | 2027-05-30 | Not present in API response | `2026/27` |
| FL1 | 2015 | 2497 | 2026-08-22 | 2027-05-29 | Not present in API response | `2026/27` |

The label is generated from dates and stored in `catalog.seasons.name`, which V4 requires to be non-null. Provider season IDs remain external identities in `integration.season_refs.external_id`. No migration was needed.

## C. Bootstrap implementation

- `CatalogBootstrap` enforces the exact provider code and five competition code/provider-ID/name mappings. It validates all input, including season external IDs and ordered, non-null dates, before database operations.
- `SeasonLabelGenerator` creates `YYYY/YY` display labels from dates, rejects null/reversed date ranges, formats same-year seasons, and handles years ending in `00`.
- `CatalogBootstrapRepository` preserves provider season IDs in reference rows and generated labels in canonical season names. Conflicting identities/dates fail without reassignment or overwrite.
- Bootstrap is transactional and obtains a PostgreSQL transaction-level advisory lock. Current-season transitions clear the old current flag and activate the target atomically. Multi-competition processing is sorted. No public bootstrap endpoint or automatic startup bootstrap exists.
- Integration tests use the five actual API provider IDs and dates as test inputs. They verify resulting season labels, exact dates, external season IDs, and idempotency in disposable PostgreSQL; they do not create production data.

## D. Free-tier request governance

The Free plan advertises 10 API calls per minute. The implementation allows at most 8 Football-Data.org admissions in each rolling 60-second period. It uses `ops.provider_request_log` as durable shared state and a PostgreSQL transaction advisory lock to serialize concurrent admissions across backend instances. The database clock determines the window, and committed request reservations survive process restarts. Every Football-Data.org call passes through `FootballDataClient` and the limiter; unrelated providers have separate provider IDs and do not consume this quota.

Exhaustion rejects locally with HTTP 429 and a computed `Retry-After`, without sending or retrying the upstream request. Shared database/table/provider-row/grant failures fail closed with sanitized HTTP 503; no process-local fallback is used. Provider HTTP 429 remains separately classified; documented `X-RequestCounter-Reset` is translated to safe retry metadata when valid. No cache was introduced.

Disposable PostgreSQL 17 tests verify cross-instance and concurrent enforcement, rolling-window expiration, restart persistence, provider isolation, and exhausted-budget retry timing. Client/error tests verify transport rejection/admission, no retry on provider 429, distinct authentication errors, and sanitized infrastructure failures. Production must have the V4 request-log table, provider row, and suitable runtime grants/RLS; those were not checked. No schema migration was created.

## E. Acceptance checklist

### Provider verification

- [x] Provider identity approved.
- [x] Correct provider code.
- [x] Correct API base URL and authentication configuration.
- [x] Account settings list all five approved competitions.
- [x] Authenticated catalogue request returned HTTP 200.
- [x] All five individual competition requests returned HTTP 200.
- [x] All five provider competition IDs match approved mappings.

### Season verification

- [x] Five current-season IDs obtained.
- [x] Five actual start dates obtained.
- [x] Five actual end dates obtained.
- [x] Missing provider season-name field documented honestly.
- [x] Application-generated labels derive as `2026/27` from the supplied dates.
- [x] Season labels, provider IDs, and dates persisted and verified using PostgreSQL 17 integration tests.

### Bootstrap implementation

- [x] Provider identity validation verified.
- [x] Competition identity validation verified.
- [x] Season identity/date validation and label generation verified.
- [x] Idempotency verified.
- [x] Transaction rollback verified.
- [x] Concurrent identical and conflicting requests verified.
- [x] Conflict handling verified.

### Database verification

- [x] PostgreSQL integration tests executed successfully.
- [x] Skipped tests are reported accurately; none were skipped in the successful final run.
- [x] No production database was accessed or modified.

### Free-tier request governance

- [x] Shared rolling-window limiter allows at most 8 calls per 60 seconds across backend instances in disposable PostgreSQL tests.
- [x] Concurrent admissions cannot exceed the shared allowance; committed reservations survive limiter/application object recreation.
- [x] Quota exhaustion returns controlled 429 with retry duration; limiter infrastructure failure returns sanitized 503 and fails closed.
- [x] All Football-Data.org requests use the centralized client; provider 429 does not trigger an automatic retry.
- [ ] Production runtime schema, provider row, RLS, and grants verified; target-database preflight remains separate.

## F. Test and environment status

Successful commands on 2026-12-19:

```text
mvn -o "-Dmaven.repo.local=C:\Users\hoang\.m2\repository" "-Dtest=CatalogBootstrapTest,SeasonLabelGeneratorTest" test
13 tests, 0 failures, 0 errors, 0 skipped — BUILD SUCCESS

mvn -o "-Dmaven.repo.local=C:\Users\hoang\.m2\repository" "-Dtest=FootballDataRateLimiterIntegrationTest,CatalogBootstrapIntegrationTest" test
24 tests, 0 failures, 0 errors, 0 skipped — BUILD SUCCESS

mvn -o "-Dmaven.repo.local=C:\Users\hoang\.m2\repository" test
66 tests, 0 failures, 0 errors, 0 skipped — BUILD SUCCESS
```

Docker was inaccessible from the sandboxed process; the elevated test run connected to Docker Desktop and started disposable PostgreSQL 17 containers. The final run passed all 19 catalogue integration tests, all 5 shared-limiter integration tests, all 6 database foundation integration tests, and all 66 full-suite tests with no failures, errors, or skips. The cached Maven clean plugin is incomplete, so a `clean` goal could not run; compilation and test goals succeeded incrementally.

Before any future production bootstrap, perform a target-database provider/reference preflight. No target database was inspected.

**Gate 2 remains OPEN pending production limiter database/grant verification and the separate target-database identity/reference preflight.** Provider evidence, local shared governance, and PostgreSQL bootstrap verification are complete. No Gate 4 work has started.
