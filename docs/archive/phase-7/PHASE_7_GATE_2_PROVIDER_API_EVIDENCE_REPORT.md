# Phase 7 Gate 2 — Football-Data.org Provider API Evidence

## Verification summary

This report preserves two distinct evidence events:

- The earlier authenticated verification completed successfully and returned HTTP 200 for the catalogue and all five approved competition resources. Competition and season data from that run remain historical API evidence.
- The latest re-verification, on `2026-12-23 03:10 +07:00`, was **BLOCKED** at TCP connection establishment. It did not reach TLS or HTTP and did not independently reconfirm any competition or season data.

The latest blocked attempt does not erase the earlier successful API responses. Conversely, those earlier responses do not establish that the latest attempt succeeded.

## Latest verification attempt — 2026-12-23 03:10 +07:00

| Check | Result |
|---|---|
| Existing `.env` key configured | `configured=true` |
| Configured API base URL | `https://api.football-data.org/v4` |
| DNS | Success |
| TCP to `api.football-data.org:443` | Failure |
| TLS | Not reached |
| HTTP | No response; no HTTP status |
| Captured exception type | `System.Management.Automation.MethodInvocationException` |
| Captured exception message | `Exception calling "Wait" with "1" argument(s): "One or more errors occurred."` |
| Inner socket exception | Not captured; underlying reason is undetermined |

The diagnostic exposed only the wrapper exception from awaiting the asynchronous TCP connection. No further TCP attempt was made to obtain an inner exception, and no authenticated request was sent.

| Exact authenticated GET | Result |
|---|---|
| `/v4/competitions` | Not attempted; TCP failed before HTTP |
| `/v4/competitions/2021` | Not attempted; TCP failed before HTTP |
| `/v4/competitions/2014` | Not attempted; TCP failed before HTTP |
| `/v4/competitions/2002` | Not attempted; TCP failed before HTTP |
| `/v4/competitions/2019` | Not attempted; TCP failed before HTTP |
| `/v4/competitions/2015` | Not attempted; TCP failed before HTTP |

**Latest re-verification verdict: BLOCKED.** This attempt independently verified no competitions and returned no season metadata. No credentials were exposed.

## A. Approved provider identity and account-page evidence

| Field | Evidence |
|---|---|
| Provider display name | Football-Data.org |
| Internal provider code | `FOOTBALL_DATA_ORG` |
| API version / base URL | v4 / `https://api.football-data.org/v4` |
| Authentication | Existing `FOOTBALL_API_KEY` sent as `X-Auth-Token`; value and request header omitted |
| Latest environment check | `.env` configured: `true`; key value and identifying details omitted |
| Account settings evidence | User-provided settings page listed all five approved competitions as available |

Account settings are account-page evidence only. They are not proof of successful authenticated API access. International Friendlies remains excluded.

## B. Historical connectivity and authenticated API evidence

The following results are from the earlier successful authenticated API verification, not the latest blocked re-verification. Earlier connectivity diagnostics recorded DNS resolution, a sandboxed TCP failure, and a successful TCP connection in an unsandboxed attempt. That earlier successful connection was followed by authenticated HTTP responses. These historical observations do not identify the cause of the latest TCP failure.

| Historical request | HTTP status | Result |
|---|---:|---|
| `GET /v4/competitions` | 200 | Authenticated catalogue returned; five approved competitions were present |
| `GET /v4/competitions/2021` | 200 | Competition resource returned |
| `GET /v4/competitions/2014` | 200 | Competition resource returned |
| `GET /v4/competitions/2002` | 200 | Competition resource returned |
| `GET /v4/competitions/2019` | 200 | Competition resource returned |
| `GET /v4/competitions/2015` | 200 | Competition resource returned |

The historical catalogue and individual responses matched the approved identities:

| Internal code | Provider ID | Provider name | Historical authenticated access | Historical HTTP status |
|---|---:|---|---|---:|
| PL | 2021 | Premier League | Yes | 200 |
| PD | 2014 | Primera Division | Yes | 200 |
| BL1 | 2002 | Bundesliga | Yes | 200 |
| SA | 2019 | Serie A | Yes | 200 |
| FL1 | 2015 | Ligue 1 | Yes | 200 |

## C. Historical current-season API evidence

These values came from the earlier successful authenticated individual competition responses' `currentSeason` objects. The provider responses did not supply a season `name` field. These values were not independently reconfirmed in the latest blocked attempt.

| Competition | Provider competition name | Current provider season ID | Start date | End date | Provider season name |
|---|---|---:|---|---|---|
| PL | Premier League | 2502 | 2026-08-21 | 2027-05-30 | Not supplied in response |
| PD | Primera Division | 2518 | 2026-08-16 | 2027-05-30 | Not supplied in response |
| BL1 | Bundesliga | 2522 | 2026-08-28 | 2027-05-22 | Not supplied in response |
| SA | Serie A | 2494 | 2026-08-23 | 2027-05-30 | Not supplied in response |
| FL1 | Ligue 1 | 2497 | 2026-08-22 | 2027-05-29 | Not supplied in response |

The application derives display label `2026/27` from these date ranges. This is application-generated metadata, not a provider API field. Provider season IDs remain the external season identities.

## D. Shared Free-tier request governance

The account settings evidence advertises 10 calls per minute. The backend reserves at most 8 Football-Data.org requests in a rolling 60-second window. It reuses PostgreSQL `ops.provider_request_log`; each reservation is protected by a PostgreSQL transaction advisory lock, counted using the database clock, and committed before the upstream request. This coordinates instances sharing that database and retains reservations across restarts. No Redis, cache, new table, or migration was added.

Provider methods route through `FootballDataClient`, which acquires quota immediately before HTTP execution. Quota exhaustion returns HTTP 429 with a calculated `Retry-After` and does not send or retry the provider call. Database/table/provider-row/grant failure fails closed with sanitized HTTP 503 and no process-local fallback. Provider HTTP 429 remains `RATE_LIMIT`, is not retried, and surfaces the provider-documented `X-RequestCounter-Reset` value as `Retry-After` only when it parses as a bounded integer. Authentication errors remain `AUTHENTICATION`. No cache exists or was added.

Local verification uses disposable PostgreSQL 17 and covers independent limiter instances, concurrent requests, rolling-window boundaries, persistence across restarts, unrelated-provider isolation, exhausted quota, and unavailable infrastructure. Client and error-handler tests cover rejected requests not reaching transport, admitted requests reaching transport, no hidden retries, safe retry metadata, and distinct authentication/rate errors.

## E. Latest local Docker acceptance results

The latest confirmed offline Docker acceptance run completed with **94 tests, 0 failures, 0 errors, and 0 skipped**. This extends the earlier 77-test Gate 2/3 acceptance run with fixture ingestion tests. The older 71- and 77-test totals describe their own historical runs and are superseded by this acceptance result.

| Test class | Passed |
|---|---:|
| `CatalogBootstrapIntegrationTest` | 19 |
| `CatalogBootstrapTest` | 7 |
| `SeasonLabelGeneratorTest` | 6 |
| `DatabaseFoundationIntegrationTest` | 6 |
| `DatabaseReadinessServiceTest` | 2 |
| `DatabaseStartupCheckTest` | 7 |
| `FootballDataClientTest` | 7 |
| `FootballDataErrorHandlerTest` | 3 |
| `FootballDataParserTest` | 8 |
| `FootballDataRateLimiterIntegrationTest` | 9 |
| `Gate2DockerAcceptanceIT` | 1 |
| `FootballDataServiceTest` | 2 |
| `FixtureImportIntegrationTest` | 14 |
| `FixtureTransactionRollbackIntegrationTest` | 1 |
| `FixtureStatusMapperTest` | 1 |
| `ManualFixtureImportRunnerTest` | 1 |
| **Total** | **94** |

These are local tests against disposable PostgreSQL/Docker infrastructure. They do not verify production database state or independently reconfirm provider API access.

## F. Production assumptions and Gate 2 status

Production assumptions remain unverified. The production database has not been contacted. The `FOOTBALL_DATA_ORG` provider identity row and runtime permissions/RLS for the limiter's `SELECT`, `INSERT`, and cleanup `DELETE` on `ops.provider_request_log` (plus required schema `USAGE`) have not been verified there. No production catalogue records have been created or modified. No target-database preflight has been completed.

**Gate 2 remains OPEN pending target-database preflight.** Historical provider API verification succeeded for all five approved competitions and included the current-season IDs and dates above. The latest provider re-verification remains BLOCKED before HTTP and did not reconfirm those results. Local Docker acceptance passed at 94/94, but it does not close the production preflight or independently reconfirm provider connectivity.
