# Manual Football-Data.org Fixture Import

## Scope and safety boundary

The worker has a bounded manual import command. It is disabled by default, is not invoked by API startup, worker startup, readiness checks, or scheduling, and makes no automatic production writes. The command imports one approved competition and one current or explicitly selected season per invocation. It requests a single date-bounded competition matches batch, with at most one additional retry for a network error or HTTP 5xx when the operator allows a second request.

This command is an implementation capability, not production activation approval. Do not point it at Supabase until the production V4 schema, runtime role, grants/RLS, references, backup/snapshot, and first-write plan have been verified and approved. Do not use the production database for tests. No production import was run for this implementation.

The data path is:

`Football-Data.org v4 → FootballDataClient → shared PostgreSQL rate limiter → parser/normalizer → provider-reference resolution → per-fixture PostgreSQL transaction`

The worker reads existing provider, competition, season, and team references. It never bootstraps or creates catalogue/team data. It writes canonical events, home/away participants, and provider event references. No raw provider response archive or new schema object is used. No database-backed read endpoint was added; the existing provider proxy contract remains unchanged for the later frontend integration phase.

## Credentials and local database configuration

Supply `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, and `FOOTBALL_API_KEY` through a secure local secret/environment manager to the process that runs Maven. Do not place values in command history, source files, reports, screenshots, or chat. The app requires a PostgreSQL connection at startup. The local database must be a disposable V4 database with the approved provider, competition, season, and team references already seeded. `schema_v4.sql` is a fresh-install definition: use it only to create a disposable local database, never against Supabase.

For Testcontainers verification, use the repository's existing workspace Maven cache and Docker-enabled environment. Those tests install V4 into disposable PostgreSQL containers, create test-only catalogue/team references, and use mocked HTTP responses.

## Local dry-run

Run this from PowerShell after the four required values are securely available to the child process and the datasource points to a disposable local V4 database:

```powershell
mvn -o "-Dmaven.repo.local=D:\GitHub\BoxScoreLookup\target\m2-repository" spring-boot:run `
  "-Dspring-boot.run.profiles=worker" `
  "-Dspring-boot.run.arguments=--ingestion.manual.enabled=true --ingestion.manual.competition=PL --ingestion.manual.dry-run=true --ingestion.manual.max-requests=1 --ingestion.manual.max-fixtures=100"
```

Optional scope arguments are `--ingestion.manual.season=<provider-season-id>`, `--ingestion.manual.date-from=YYYY-MM-DD`, and `--ingestion.manual.date-to=YYYY-MM-DD`. Dates are intersected with the selected season's canonical dates. If the season is omitted, exactly one canonical `is_current` season must resolve. The five accepted competition codes are `PL`, `PD`, `BL1`, `SA`, and `FL1`; International Friendlies is rejected. The response's competition/season IDs and dates are checked against the selected scope.

The default request cap is 1 and the maximum allowed cap is 8. The fixture cap defaults to 100 and cannot exceed 500. If the provider returns more than the fixture cap, the run reports the condition and persists nothing; it does not silently truncate. Use a narrower date range to reduce the batch.

Dry-run fetches, applies the shared limiter, parses the response, resolves team references, and classifies expected inserts/updates/unchanged/conflicts. It performs no event, participant, reference, or catalogue writes. **The shared limiter necessarily commits one `ops.provider_request_log` reservation for every upstream attempt, including a dry-run.** That durable reservation is required to protect the shared provider budget and is not a fixture-data write. Preview classifications are subject to concurrent database changes before a later actual run.

## Local actual import

Only after reviewing a successful dry-run against the same disposable local database, rerun with the explicit import confirmation:

```powershell
mvn -o "-Dmaven.repo.local=D:\GitHub\BoxScoreLookup\target\m2-repository" spring-boot:run `
  "-Dspring-boot.run.profiles=worker" `
  "-Dspring-boot.run.arguments=--ingestion.manual.enabled=true --ingestion.manual.competition=PL --ingestion.manual.dry-run=false --ingestion.manual.confirm-import=IMPORT_FIXTURES --ingestion.manual.max-requests=1 --ingestion.manual.max-fixtures=100"
```

Add the optional season/date arguments from the previous section only when the operator intends that exact narrower scope. Each valid fixture gets its own `REQUIRES_NEW` transaction containing the event, participants, and provider reference. If a later fixture fails, earlier committed fixtures remain; rerunning the same bounded import is idempotent. There is no automatic cleanup or deletion. The per-event advisory lock and V4 unique provider-reference constraints protect concurrent duplicate delivery.

The current season or selected season must already have complete canonical dates. Each fixture's provider competition/season identifiers must agree with the requested scope. Both provider team IDs must resolve through existing `integration.entity_refs` to `TEAM` entities in the same canonical sport. Unresolved or conflicting fixture identities are reported and skipped; team/catalogue rows are never created automatically.

## Provider pacing, retries, and summaries

Every provider attempt goes through `FootballDataClient` and the shared PostgreSQL limiter. The limit remains 8 admissions per rolling 60 seconds across callers that share the database. A failed connection after admission consumes a rolling-window reservation because it was an upstream attempt. Expired limiter reservations are cleaned by the existing limiter; no process-local fallback exists.

The importer makes at most one retry, after 250 ms, for a network failure or HTTP 5xx, and only if the remaining `max-requests` allowance permits it. Authentication, entitlement, 4xx, malformed response, local quota exhaustion, and provider HTTP 429 are not retried. A provider 429 is reported with safe retry metadata when available; rerun only after the indicated wait. There is no unbounded loop, overlapping scheduled task, or repeated per-fixture fetch.

The completion log reports mode, provider attempts, avoided requests (currently zero; no response cache is implemented), examined/inserted/updated/unchanged/skipped fixtures, failures, and fixture transaction attempts. It does not log credentials, SQL text, or response payloads. A single competition batch and per-fixture idempotency allow a stopped run to be safely repeated for the same bounded scope; there is no checkpoint table in this first slice.

## Read-only production preflight and first-write activation

The database preflight and fixture dry-run are separate operations. The preflight does not call Football-Data.org, does not acquire the shared limiter, and does not insert a row into `ops.provider_request_log`. It uses the configured Spring datasource and read-only SQL only. The fixture dry-run does call Football-Data.org and commits one shared limiter reservation for each upstream attempt.

### Explicit one-shot database preflight

The command activates only the `preflight` profile and the `database.preflight.enabled` opt-in. It is disabled by default and does not activate the worker profile or the fixture-import runner. Supply only the datasource variables named below through the existing secure process-environment mechanism; `FOOTBALL_API_KEY` is not needed for preflight.

```powershell
mvn -o "-Dmaven.repo.local=D:\GitHub\BoxScoreLookup\target\m2-repository" spring-boot:run `
  "-Dspring-boot.run.profiles=preflight" `
  "-Dspring-boot.run.arguments=--database.preflight.enabled=true"
```

Optional exact season-reference check (must use one approved competition and its existing provider season ID):

```powershell
mvn -o "-Dmaven.repo.local=D:\GitHub\BoxScoreLookup\target\m2-repository" spring-boot:run `
  "-Dspring-boot.run.profiles=preflight" `
  "-Dspring-boot.run.arguments=--database.preflight.enabled=true --database.preflight.competition=PL --database.preflight.season=<provider-season-id>"
```

The command connects to the database selected by `SPRING_DATASOURCE_URL`, using `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`. Do not put their values in command text or send them in chat. The process terminates after its report. `PASS` means the inspected schema, privileges, RLS bypass/policy availability, and catalogue references met these checks. `BLOCKED` means at least one required prerequisite is missing or conflicting. `INCONCLUSIVE` means inspection could not establish the required evidence. If the effective role is subject to RLS and applicable policies exist, the report remains `INCONCLUSIVE`: policy metadata does not prove their predicates permit the intended fixture rows or writes. Neither `PASS` nor local Testcontainers evidence authorizes a production write.

The preflight uses a `REQUIRES_NEW` Spring JDBC transaction with the connection marked read-only and executes PostgreSQL `SET TRANSACTION READ ONLY` before inspection queries; it also reports PostgreSQL's `transaction_read_only` setting. It reads server/database/effective-role identity and role attributes; checks schema version 4 in `public.database_schema_version`; verifies required schemas, tables, and importer-used columns; checks the fixture-path foreign keys, uniqueness/check constraints, supporting index definitions and validity, and the enabled sport-event updated-at trigger; checks the effective role's schema and table privileges; inspects RLS enabled/forced flags, policy commands, roles, and expressions; and verifies the approved provider, Football sport, all five competition references, an optionally selected season reference, and consistency of existing provider references to TEAM entities. This is focused importer-structure verification, not a complete structural comparison of every V4 object. It does not create absent references. It cannot prove that unknown provider team IDs for a future fixture batch are present without the later provider response; the actual importer resolves those IDs and skips missing ones.

No sequence privileges are needed by the current fixture importer or limiter. Their inserts rely on V4 UUID primary-key defaults (`gen_random_uuid()`), not sequence-backed IDs or `nextval()` calls. The preflight therefore checks the actual schema/table privileges used by those SQL operations and does not add sequence grants to its matrix.

Production Supabase remains unavailable to this checkout and has not been contacted. The ordinary startup check only verifies that a JDBC connection can be opened; it is not this preflight. The preflight must be run by the owner only after securely configuring the authorized datasource. Do not treat local Testcontainers output as production permission or RLS evidence.

Before a future production dry-run, the owner must securely configure the authorized datasource and provider key for the process and obtain read-only results establishing:

- Database identity/version and V4 marker plus required object/column/constraint/index/trigger presence.
- Actual JDBC principal/effective role, ownership, superuser and `BYPASSRLS` attributes.
- Schema `USAGE`, required table privileges, RLS enabled/forced state, and applicable policies.
- Provider, sport, approved competition/current-season, team, and provider-reference identities without creating or changing data.
- Recoverable recent backup/snapshot availability before any business-data write.

The limiter needs schema access and `SELECT`, `INSERT`, `DELETE` on `ops.provider_request_log`; the catalog lookup needs `SELECT` on provider/catalog/reference tables; fixture persistence needs `SELECT` on identities/references plus `INSERT` and `UPDATE` on events/participants/event_refs. The preflight also needs `USAGE` on `public` and `SELECT` on `public.database_schema_version`. Actual production grants/RLS remain unverified until the command is run against the authorized target.

Before the first production import, perform a bounded dry-run and present exact competition/season/date scope, provider-attempt cap, fixture count, expected inserts/updates/unchanged/skips, affected tables, transaction boundaries, backup evidence, and rollback limitations. Wait for explicit approval of that first write. Do not run production rollback tests, bootstrap, migrations, fresh-install SQL, or cleanup SQL. Recurring scheduling remains disabled and requires separate review.

## Stop and monitoring

The process exits after its single batch; there is no background loop to stop. If a process is still active, stop it with Ctrl+C. A provider or database error is reported with a safe category/status and the process exits rather than retrying indefinitely. The maximum transient retry delay is fixed at 250 ms; a provider `Retry-After` is reported but not slept through automatically.

No automatic schedule is enabled. `WorkerSchedulingConfiguration` only enables scheduling infrastructure under the worker profile and has no ingestion task. The manual runner exists only under the `worker` profile and only when `ingestion.manual.enabled=true`. Add a scheduled task only after manual production operation, provider budget, multi-instance coordination, observability, and deployment controls receive a separate review.
