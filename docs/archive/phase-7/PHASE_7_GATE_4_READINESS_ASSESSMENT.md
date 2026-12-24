# Phase 7 — Gate 4 Fixture Ingestion Readiness and Offline Acceptance

## Gate status

- **Gate 1:** PASS for the documented local foundation verification; external deployment prerequisites remain outstanding.
- **Gate 2:** **OPEN.** Offline implementation and acceptance are PASS. Target production preflight is BLOCKED because authorized datasource settings are unavailable in this local process. Production schema, role/RLS/grants, references, and backup status remain unverified.
- **Gate 3:** **PASS** for local provider mock, parser, proxy, and Docker acceptance verification. It does not establish live provider connectivity or production permissions.
- **Gate 4:** **LOCAL IMPLEMENTATION AND ACCEPTANCE: PASS; PRODUCTION ACTIVATION: BLOCKED.** Manual V4 fixture ingestion is implemented and tested against disposable PostgreSQL with mocked HTTP. No production import, production read-back, or deployment was performed.
- **Gate 5+:** No later Phase 7 gate definitions were found in the repository.

## Implemented first fixture slice

The worker-only manual command is disabled by default and requires `ingestion.manual.enabled=true`. It accepts one approved competition, the canonical current season or a selected provider season ID, an optional date range clamped to the season, a provider-attempt maximum, and a fixture maximum. It requests one batch through `FootballDataClient`, which applies the shared PostgreSQL limiter before each HTTP attempt. Only network failures and HTTP 5xx may retry once, after a 250 ms delay and only when the explicit request budget allows. HTTP 429, authentication, entitlement, other 4xx, malformed responses, and local quota failures stop without retry loops.

The import resolves the approved provider/competition/season and both team identities through existing V4 references. It does not create catalogue/team data. Valid fixtures persist an `events.sport_events` row, two `events.event_participants` rows, and an `integration.event_refs` row in one `REQUIRES_NEW` transaction per fixture. Provider event identity is protected by a transaction advisory lock and the existing provider-reference unique constraints. Existing equivalent records are unchanged; authoritative changed status, kickoff, stage/matchday, and full-time scores update without replacing canonical identities; stale provider `lastUpdated` values are ignored. Conflicting event/participant identities are rejected. Unknown provider statuses map to `UNKNOWN` while the exact provider status remains in `integration.event_refs.external_status`.

No raw response archive, migration, new table, automatic ingestion schedule, controller route, or provider proxy contract change was introduced. `docs/MANUAL_FIXTURE_INGESTION.md` documents commands, bounds, safety, production preflight prerequisites, and the first-write approval boundary.

## Dry-run and production boundary

Dry-run fetches and normalizes within the selected scope, uses the shared limiter, resolves references, and previews expected outcomes without writing catalogue, event, participant, or event-reference data. The shared limiter necessarily commits `ops.provider_request_log` reservations for upstream attempts, including dry-runs; its durable accounting cannot be bypassed.

Production Supabase was not contacted. Its V4 objects, actual runtime principal, privileges, RLS behavior, provider/catalogue/team references, and recoverable backup/snapshot have not been checked. No production records were created or modified. The ordinary startup connection check is not a production preflight. First production write remains blocked until read-only preflight and backup evidence are available and the owner approves the exact scope, expected changes, affected tables, transaction boundaries, and rollback limitations.

## Local verification

Focused fixture implementation tests used disposable PostgreSQL 17/Testcontainers and mocked `MockRestServiceServer` responses:

- `FixtureImportIntegrationTest`: 14 tests covering dry-run business-data write isolation, shared limiter use per attempt, insert/read relationships, repeat delivery, updates including a zero score, identity mismatch, missing home/away references, conflict preservation, concurrent duplicate delivery, fixture/request bounds, transient retry, 429 no-retry, and safe retry metadata.
- `FixtureTransactionRollbackIntegrationTest`: 1 PostgreSQL test proving a provider-reference failure rolls back the event and both participants.
- `FixtureStatusMapperTest`: 1 status mapping test.
- `ManualFixtureImportRunnerTest`: 1 worker-only and explicit-enable condition test.

Focused result: **17 tests, 0 failures, 0 errors, 0 skipped**. The full offline acceptance profile also passed: **94 tests, 0 failures, 0 errors, 0 skipped**. This included the new fixture persistence and rollback integration coverage, the existing Gate 2/3 suites, and disposable PostgreSQL containers.

## Remaining activation work

1. Securely configure an authorized datasource in the owner-controlled process; do not share secret values.
2. Complete read-only production schema, role, RLS/grant, and provider/catalogue/team-reference verification.
3. Confirm a recent recoverable backup or snapshot.
4. Run a bounded production dry-run and present exact expected counts and rollback limitations.
5. Obtain explicit owner approval before the first production business-data write.
6. Verify production read-back and repeat-import idempotency after that approved write. Keep recurring scheduling disabled pending a separate review.

**Gate 4 local implementation is complete and locally verified. Production activation remains blocked; this report does not claim production readiness.**
