# Phase 7 Gate 2 — Rate Limiter and Catalogue Hardening Audit

Audit date: 2026-12-23  
Scope: read-only source, test, schema, and existing Surefire report inspection. No source code, tests, or schema files were changed; `.env` and credentials were not read. No database or provider API was contacted. Docker/Hyper-V were not started during this audit.

**Historical snapshot note:** This audit records the state before the subsequent approved limiter transaction-isolation hardening and Gate 3 acceptance run. Its `REQUIRED` propagation finding, five-test limiter count, and 66-test suite count are historical and are superseded by the later implementation and 2026-12-23 Docker acceptance evidence. The current limiter uses `PROPAGATION_REQUIRES_NEW`; the later PostgreSQL integration test verifies commit-before-HTTP, advisory-lock release, and survival across outer rollback. The latest full acceptance profile records 77 tests with no failures, errors, or skips. Production database preflight remains outstanding.

## A. Executive verdict

**Historical result: FAIL — MATERIAL ISSUES FOUND AT AUDIT TIME.** The transaction propagation finding below was later fixed and regression-tested; this section must not be read as the current implementation verdict.

The normal current controller → `FootballDataService` → `FootballDataClient` path has no active Spring transaction, so `TransactionTemplate` completes its reservation transaction before the HTTP request in that path. However, `TransactionTemplate` defaults to `PROPAGATION_REQUIRED`. If a caller invokes the client inside an existing transaction, admission participates in that transaction: the advisory lock can remain held across the provider HTTP call, and the reservation can later roll back after a request was sent. The implementation therefore does not guarantee the claimed commit-before-send behavior for every invocation context.

The other examined algorithm properties are sound for calls made without an enclosing transaction: the fixed advisory lock is acquired before count/insert; PostgreSQL `clock_timestamp()` is used for window comparisons and insertion; exactly eight recent records are admitted; and records exactly 60 seconds old are excluded. Production table/provider-row/RLS/grant readiness remains unverified and must remain a separate gate check.

## B. Findings

### Finding 1 — Reservation can join an outer transaction

- **Severity:** Medium; material to the unconditional global-limit claim.
- **File/method:** `src/main/java/com/boxscore/backend/provider/footballdata/FootballDataRateLimiter.java`, `acquire()` and `reserveWithinTransaction()`; `src/main/java/com/boxscore/backend/provider/footballdata/FootballDataClient.java`, `get()`.
- **Behavior:** `acquire()` calls an injected `TransactionTemplate`. No propagation override is set, so Spring’s default is `REQUIRED`. With no existing transaction, the template starts and commits its own transaction before returning. With an existing transaction, it participates instead of committing independently. `FootballDataClient.get()` then proceeds to `.retrieve().body(...)` while that outer transaction remains active.
- **Why it matters:** The transaction-scoped advisory lock may remain held during upstream latency. If the outer transaction rolls back after the provider accepted the request, its reservation is removed and a later instance can admit another request in the same rolling interval. That creates a path to exceed the shared budget.
- **Current call path:** `FootballController` and `FootballDataService` have no `@Transactional` annotation. The only inspected production `@Transactional` method is `CatalogBootstrap.bootstrap()`, which does not call `FootballDataClient`. The issue is therefore conditional on a transactional caller but is not guarded by the limiter itself.
- **Existing test coverage:** No test invokes the limiter under an existing transaction, asserts reservation commit before a mocked HTTP send, or rolls back an outer transaction after a provider request. The current integration tests call it without an outer transaction.
- **Recommended correction:** Make reservation admission explicitly independent of caller transactions (for example, a carefully configured `REQUIRES_NEW` transaction) and add tests proving the reservation commits and its advisory lock releases before transport begins, including an outer-transaction rollback case. Account for connection-pool use if an outer transaction holds a connection while the new transaction starts.

### Finding 2 — Disposable-database tests may silently skip without Docker

- **Severity:** Medium for verification; not a limiter algorithm defect.
- **Files/classes:** `FootballDataRateLimiterIntegrationTest` and `CatalogBootstrapIntegrationTest` both use `@Testcontainers(disabledWithoutDocker = true)`.
- **Behavior:** Testcontainers marks these test classes skipped when Docker is unavailable. Maven can still finish successfully while omitting all 24 PostgreSQL integration tests.
- **Why it matters:** This is relevant after the laptop reset: Docker and Hyper-V have not been started, so a new test run in the current environment may not exercise the shared PostgreSQL behavior at all.
- **Existing test coverage:** Existing Surefire XML reports inspected during this audit record 19 catalogue integration tests and 5 limiter integration tests, all with zero failures/errors/skips. Those are stored results from the earlier run, not a new run on the reset laptop.
- **Recommended correction:** Keep the skip behavior explicit in CI/test reporting and require a Docker-enabled integration run before relying on the PostgreSQL result. Do not interpret `BUILD SUCCESS` alone as proof that these tests ran.

### Finding 3 — The exact 60-second boundary is not tested

- **Severity:** Low.
- **File/method:** `src/test/java/com/boxscore/backend/provider/footballdata/FootballDataRateLimiterIntegrationTest.java`, `expiredReservationsNoLongerConsumeRollingWindow()`.
- **Behavior:** The test seeds rows aged 61 seconds. The SQL count condition is `request_started_at > clock_timestamp() - INTERVAL '60 seconds'`, so a row exactly 60 seconds old is excluded.
- **Why it matters:** The implemented boundary is internally consistent with the half-open active window `(now - 60 seconds, now]`, but the exact boundary condition is not protected by a test.
- **Existing test coverage:** The 61-second case passes in the stored Surefire report; no exact-60-second fixture is present.
- **Recommended correction:** Add deterministic database-time assertions at exactly 60 seconds and just inside/outside the boundary if exact-boundary behavior is part of the acceptance evidence.

### Finding 4 — Some competition fields are intentionally or implicitly outside the conflict check

- **Severity:** Low; production metadata remains unverified.
- **File/method:** `src/main/java/com/boxscore/backend/catalog/CatalogBootstrapRepository.java`, `ensureCompetition()`.
- **Behavior:** Existing `short_name`, `country_name`, and `country_code` are read and rejected if a non-null value differs from the approved mapping. Nulls are filled with `COALESCE`. `is_active` is always set to `TRUE` for an identity match, including when it was previously false. `competition_type` is set to `'LEAGUE'` on insert but is neither selected nor checked on an existing row.
- **Why it matters:** The requested three nullable metadata fields are hardened, but an existing competition with a conflicting `competition_type` is not rejected. Reactivating an inactive row is a deliberate observable update and should be understood by catalogue owners.
- **Existing test coverage:** The integration test checks one conflicting country name and checks that all three nullable fields are populated when missing. It does not independently seed conflicts in `short_name` or `country_code`, test metadata conflicts for all five codes, or test a conflicting existing `competition_type`.
- **Recommended correction:** Decide whether `competition_type` is part of the approved catalogue identity; if it is, validate existing non-null values against `LEAGUE`. Document or separately test the intended `is_active` reactivation policy.

### Finding 5 — Invalid provider reset-header cases are not tested

- **Severity:** Low.
- **File/method:** `src/main/java/com/boxscore/backend/provider/footballdata/FootballDataClient.java`, `retryAfterSeconds()`; `FootballDataClientTest`.
- **Behavior:** `X-RequestCounter-Reset` is preferred. A numeric value from 0 through 86,400 inclusive is returned; negative, malformed, blank, and larger values return `null`. `Retry-After` is checked only if the reset header is absent, not when the reset header exists but is invalid. A non-numeric HTTP-date `Retry-After` is ignored. No retry interval is invented when both supported numeric values are unavailable.
- **Why it matters:** The implementation is fail-safe against unsafe durations, but the valid bounds and invalid-value behavior are not directly regression-tested.
- **Existing test coverage:** One provider 429 test checks a valid reset value of 23. It does not exercise negative, malformed, blank, over-limit, absent, or fallback header values.
- **Recommended correction:** Add table-driven parsing tests for the boundaries and invalid cases, including the intended precedence/fallback rule.

## C. Transaction analysis

The call path in the current source is:

1. `FootballDataClient.get()` rejects a blank credential before quota admission. It builds the request URI/specification and then calls `rateLimiter.acquire()`.
2. `acquire()` calls `transactions.execute(...)`. `reserveWithinTransaction()` obtains `pg_advisory_xact_lock(0x464F4F5442414C44)`, resolves the `FOOTBALL_DATA_ORG` provider ID, removes expired limiter-tagged reservations, counts provider request-log rows whose `request_started_at` is strictly later than database `clock_timestamp() - 60 seconds`, and either returns a retry duration or inserts one reservation using `clock_timestamp()`.
3. **Without an ambient transaction**, Spring’s `TransactionTemplate` starts a transaction, runs the callback, and commits before `execute()` returns. The transaction-scoped advisory lock is released at that commit. Only after `acquire()` returns does `FootballDataClient` call `retrieve().body(...)`, which sends the HTTP request. A failure during connection acquisition, lock/query/delete/insert, or commit throws before transport; the outer `RuntimeException` catch maps it to `LIMITER_UNAVAILABLE`, and the handler returns a sanitized 503.
4. **With an ambient transaction**, default `PROPAGATION_REQUIRED` joins it. The template’s completion is only participation completion, not the outer database commit. The advisory lock can remain held during HTTP execution. A later outer rollback can remove the reservation after the provider call was sent. The current API call graph is not annotated transactional, but this limitation remains for any future or external transactional caller.
5. If the local budget is full, the callback performs no insert. After the transaction/participation returns, `APPLICATION_RATE_LIMIT` is thrown. The HTTP client is not reached on this branch.

Database time is consistently used in active-window comparisons, insertion, cleanup, and retry calculation. The strict `>` comparison excludes a reservation at exactly 60 seconds of age; an age of 60 seconds is treated as expired. The oldest active row’s expiry is rounded up and clamped to at least one second, yielding a local retry value from 1 to 60 seconds in the normal exhausted case.

The advisory key is a hard-coded constant, stable across instances and restarts. The lock is used by this Football-Data.org limiter path; provider rows and quota counts are scoped to the `FOOTBALL_DATA_ORG` provider ID. Rows older than 60 seconds do not count. Expired rows tagged as limiter reservations are pruned on a later admission; ordinary request-log rows are not deleted by this code. Reservation insertions run under the same lock as count, so concurrent standalone transactions serialize and cannot both claim the last slot.

## D. Test evidence

### Tests independently inspected

- `FootballDataRateLimiterIntegrationTest`: 5 PostgreSQL tests. It checks eight admissions and a ninth rejection, a retry value within 1–60 seconds, two limiter objects sharing the same database state, concurrent calls from two limiter objects, 61-second expiry, and isolation from another provider ID. Its transactions use a shared `DataSourceTransactionManager`; concurrent threads obtain separate transactions/connections. Recreating a limiter object simulates lost process-local state but does not restart a Spring application context.
- `FootballDataClientTest`: 7 tests. It checks one successful transport and limiter call, distinct 401/403/429/5xx classification, missing credentials, network errors, local rejection without an HTTP exchange, one provider 429 exchange (no retry) with a valid reset value, and limiter connection acquisition failure without transport.
- `FootballDataErrorHandlerTest`: 3 tests for local 429 plus `Retry-After`, provider 429 distinction, and sanitized 503.
- `CatalogBootstrapIntegrationTest`: 19 PostgreSQL tests, including provider/competition identity checks, one competition metadata conflict, filling missing competition metadata, dates/reference conflicts, rollback, and concurrent bootstrap calls.
- `CatalogBootstrapTest`: 7 input validation tests; `CatalogBootstrap` contains exactly the five approved provider mappings and rejects unsupported codes before repository writes.

### Tests executed during this audit

**None during the audit snapshot.** Docker/Hyper-V had not been started after the laptop reset at that point, so no container-backed result was attempted during this audit. A later confirmed Docker acceptance run is documented in the Gate 3 and provider evidence reports.

### Existing test report artifacts inspected

The Maven Surefire XML files already present in `target/surefire-reports` sum to **66 tests, 0 failures, 0 errors, 0 skipped**, including 19 catalogue and 5 limiter PostgreSQL tests. They are persisted results from the earlier Docker-enabled run. They support the historical 66-test claim, but do not establish that a test run will execute containers on the freshly reset laptop.

### Skipped behavior and uncovered requirements

- Both PostgreSQL test classes have `disabledWithoutDocker = true`; when Docker cannot be reached, the classes can be skipped while Maven succeeds. The earlier stored report shows zero skips; a new run in the current Docker-not-started state could skip them.
- No test covers an ambient outer transaction, commit-before-HTTP ordering, rollback after HTTP, or advisory-lock release before HTTP.
- No exact 60-second boundary test exists; current expiry fixture is 61 seconds old.
- The restart test constructs another limiter object against the same database but does not restart an application context.
- Fail-closed test coverage directly exercises connection acquisition failure. Lock, query, insert, and commit failures are not separately injected, although the entire `TransactionTemplate.execute()` call is inside the runtime-exception mapping and precedes HTTP execution.
- Provider reset-header parsing has only a valid-value test, not invalid/boundary/fallback cases.
- Catalogue metadata tests do not check conflicting values across all five competition mappings or the existing `competition_type` field.

## E. Gate 2 impact

The standalone current API path has useful shared PostgreSQL enforcement, distinct local/provider 429 classifications, and fail-closed database exception handling. It is reasonable to continue the remaining read-only Gate 2 checks, including target schema/provider identity and runtime grant preflight, while keeping Gate 2 open.

Do not treat the rate-governance acceptance criterion as fully proven for arbitrary invocation contexts until reservation transaction propagation is isolated from any outer transaction and the transaction-ordering case is tested. Do not treat persisted Surefire reports as a fresh post-reset Docker verification. Production permissions, provider-row availability, RLS behavior, and the target-database identity/reference preflight remain unverified. No production operation is authorized or implied by this audit.
