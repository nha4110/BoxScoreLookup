# Phase 7 Gate 2 — Evidence Preparation

## Status

**OPEN — LOCAL SHARED RATE GOVERNANCE IMPLEMENTED; PRODUCTION DATABASE PRE-FLIGHT REMAINS**

Provider identity and account/API catalogue evidence are now established. No production Supabase database was contacted and no production catalogue records were created.

## 1. Approved provider identity

| Field | Approved value |
|---|---|
| Display identity | Football-Data.org v4 |
| Internal provider code | `FOOTBALL_DATA_ORG` |
| Base URL | `https://api.football-data.org/v4` |
| Authentication | Existing `FOOTBALL_API_KEY` sent as `X-Auth-Token` |

The internal code is distinct from competition codes and provider external IDs. Bootstrap validates the approved identity and does not change provider identity values.

## 2. Account entitlement and authenticated API evidence

The user-provided account settings evidence identifies the account as Free and lists the five approved competitions as available. The page advertises 12 competitions, 10 API calls per minute, delayed scores and schedules, fixtures, and league tables. It does not advertise higher-tier advanced data. This is account-page evidence, distinct from API evidence.

The authenticated `/competitions` request and all five individual competition requests returned HTTP 200. The catalogue included all five approved competitions. Individual responses confirmed their IDs, provider names, and current-season IDs/dates:

| Code | Provider ID | Provider name | Season ID | Start date | End date | Provider season name |
|---|---:|---|---:|---|---|---|
| PL | 2021 | Premier League | 2502 | 2026-08-21 | 2027-05-30 | Not supplied |
| PD | 2014 | Primera Division | 2518 | 2026-08-16 | 2027-05-30 | Not supplied |
| BL1 | 2002 | Bundesliga | 2522 | 2026-08-28 | 2027-05-22 | Not supplied |
| SA | 2019 | Serie A | 2494 | 2026-08-23 | 2027-05-30 | Not supplied |
| FL1 | 2015 | Ligue 1 | 2497 | 2026-08-22 | 2027-05-29 | Not supplied |

The API response did not contain a season `name` field. The application derives `2026/27` from each actual start/end date and stores it as the canonical season display name. It is not represented as a provider-supplied value. The numeric provider season ID remains in `integration.season_refs.external_id`.

The initial sandbox TCP request was denied by socket permissions. An unsandboxed TCP connection to port 443 succeeded and the six authenticated GETs returned HTTP 200. No API calls beyond those six were needed.

## 3. Free-tier request governance

The Free account advertises a maximum of 10 requests per minute. The backend now reserves at most 8 Football-Data.org requests in a rolling 60-second window. `FootballDataClient` is the only provider transport path found, and every method uses this client. Local validation and missing-credential rejection happen before reservation.

The shared limiter uses the existing PostgreSQL `ops.provider_request_log` table. Each admission runs in a transaction, takes one fixed PostgreSQL transaction advisory lock shared by all instances, counts this provider's rows from the last 60 seconds using the database clock, and inserts a durable reservation before transport execution. This serializes concurrent admissions, scopes the counter to the provider ID, and preserves state across process restarts. No Redis/cache dependency or schema migration was added. The transaction lock releases before the upstream call; the committed reservation remains for the full rolling window.

At quota exhaustion, the request is not sent and the API returns HTTP 429 with `Retry-After` calculated from the oldest reservation. If PostgreSQL, the request-log table, provider identity row, or required grants are unavailable, the request fails closed with a sanitized HTTP 503; there is no local fallback or automatic retry. Provider HTTP 429 remains a distinct `RATE_LIMIT` error. The documented `X-RequestCounter-Reset` response value is exposed as safe `Retry-After` metadata when it is a valid bounded number; provider errors are never retried automatically.

Disposable PostgreSQL integration tests cover admission, exhaustion, retry duration, two independent limiter instances, concurrent admission, expired rows, restart persistence, unrelated provider isolation, and infrastructure unavailability. Client/error-handler tests verify rejected calls do not reach the HTTP client, successful admissions do, provider 429 is not retried, and auth failures remain distinct.

No response cache exists or was added. Cache freshness remains a separate product decision. Production use requires the deployed database to have V4 `ops.provider_request_log`, the `FOOTBALL_DATA_ORG` provider row, and runtime `SELECT`/`INSERT` access that works under its RLS/grants. Those production facts were not verified here; failure is closed. No production database was contacted.

## 4. Season label and schema

`catalog.seasons.name` is `NOT NULL` and unique per competition. Provider season IDs are stored independently in `integration.season_refs.external_id`. `SeasonLabelGenerator` formats verified dates as `YYYY/YY`; it rejects null dates and reversed ranges. No schema migration is required, and the label does not replace provider season identity.

## 5. Gate 2 verification status and remaining work

1. PostgreSQL 17/Testcontainers verification completed on 2026-12-19: all 19 catalogue integration tests and all 5 shared-limiter integration tests passed, with no failures, errors, or skips. The complete Maven suite passed 66 tests with no skips.
2. Local shared quota control is implemented and verified against disposable PostgreSQL. Production schema/provider-row/grant readiness remains unverified.
3. Perform a target-database provider/reference preflight before any future production bootstrap. No target database was inspected.

## Decision

**OPEN — PROVIDER EVIDENCE, CATALOGUE TESTS, AND LOCAL SHARED REQUEST GOVERNANCE ARE COMPLETE; PRODUCTION LIMITER DATABASE READINESS AND PRE-BOOTSTRAP TARGET PREFLIGHT REMAIN UNVERIFIED.** International Friendlies remains excluded. No production catalogue data has been created.
