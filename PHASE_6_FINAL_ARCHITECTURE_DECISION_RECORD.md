# BoxScoreLookup Phase 6 — Final Architecture Decision Record

**Status:** Architecture decisions approved; this record does not authorize implementation or production changes.  
**Evidence reviewed:** Current Java/configuration source, root `schema_v4.sql`, local architecture documents, and the locally available `origin/main` frontend source snapshot. No production database, provider API, Render service, or Vercel deployment was contacted.

## 1. Executive summary

The current Spring application is still a Football-Data.org v4 proxy. Its six football routes synchronously call the provider and return `JsonNode` responses. The database foundation is present: Spring JDBC, PostgreSQL, startup connectivity checks, a readiness endpoint, one catalog repository, and API/worker profiles. The worker profile currently has scheduling infrastructure but no synchronization jobs.

The V4 SQL provides canonical catalog and event tables, provider reference mappings, standings tables, and operational tables for runs, jobs, retries, checkpoints, coverage, quality issues, and request logs. It does not seed provider/sport/catalog rows. Its reference uniqueness constraints support provider-ID resolution. It enables RLS on application tables but defines no policies or grants; actual Supabase permissions remain unknown.

The requested league codes are publicly documented as `PL` (Premier League, ID 2021), `PD` (La Liga, ID 2014), `BL1` (Bundesliga, ID 2002), `SA` (Serie A, ID 2019), and `FL1` (Ligue 1, ID 2015). The public coverage page currently lists these five under Free Tier, but the account’s effective entitlements are not verified. “International Friendlies” remains a desired competition; its code and account availability are unknown. Do not invent a code or substitute another competition. Resolve the current season from verified provider competition data; do not hardcode a year.

**Approved architecture:** Use a controlled hybrid catalog bootstrap; synchronize current-season fixtures/results and latest standings for selected competitions; derive team history from synchronized events and team search from the synchronized catalog; use V4 reference tables for all provider-to-canonical identity mapping; run one persistent Render worker; and keep API reads separate from ingestion. Centralize the approved refresh intervals and enforce an automated provider-request budget of 70% of verified quota. For latest-only standings, add a PostgreSQL uniqueness constraint across the snapshot grouping with nullable grouping fields treated as equal, then replace entries atomically. That DDL is expected in a separately reviewed schema operation after PostgreSQL-version and existing-data preflight; it was not executed here.

The product and architecture choices are approved. Provider entitlements, current seasons, actual Supabase access, provider quota, and deployment details remain operational verification gates before implementation or production deployment.

## 2. Confirmed user decisions

These are approved requirements and decisions, not inferences from code:

- Provider: Football-Data.org v4; canonical store: Supabase PostgreSQL V4.
- Initial target scope: International Friendlies, Premier League, La Liga, Bundesliga, Serie A, Ligue 1; current season only and no broad historical backfill.
- Team history/search is limited to events and teams within synchronized scope.
- No player, lineup, incident, or advanced analytics ingestion in the initial release without a verified product requirement.
- Scheduled refresh, not real-time synchronization.
- One persistent Render worker initially, separate from the API; worker owns writes and sync, API owns user reads.
- Internal IDs are V4 UUIDs; existing frontend-facing responses continue to expose provider numeric IDs and retain existing route/response structures where practical.
- Provider keys, database credentials, and backend shared secrets remain server-side; do not expose write credentials to the API if they are not needed there.
- Standings use latest state by competition, season, and applicable grouping. Do not create a historical standings archive as part of regular refresh.
- Use the refresh intervals in section 7. Upcoming fixture windows use the shorter applicable interval; automated scheduled work is capped at 70% of verified provider quota, with the remaining 30% reserved for recovery and unexpected demand.
- Use separate API-reader, worker-writer, and schema-administration responsibilities. Do not silently substitute a privileged shared credential if role separation is unavailable.
- Unknown or conflicting provider identities stop dependent writes and require a data-quality record and review. Names alone never authorize a merge.

## 3. Verified existing architecture

### Provider and API

`FootballDataService` uses the fixed base URL `https://api.football-data.org/v4`, injects `FOOTBALL_API_KEY`, and attaches it as `X-Auth-Token`. It implements six GET resources: competition standings, competition matches, match detail, team detail, team matches, and team search. It parses responses to `JsonNode` and returns upstream status/body; it does not normalize or persist results. `football.api-url` is also declared in `application.properties`, but the service ignores it. See [FootballDataService.java](src/main/java/com/boxscore/backend/service/FootballDataService.java#L20) and [application.properties](src/main/resources/application.properties#L27).

`FootballController` exposes the six routes under `/api/football`; `BackendSecretFilter` protects that path with `X-Backend-Secret`. `GET /health` is static liveness, `GET /ready` runs `SELECT 1`, and `GET /api/health` makes several provider calls. `/api/health` is not protected by the `/api/football/**` filter and should not be used as a frequent readiness probe. See [FootballController.java](src/main/java/com/boxscore/backend/controller/FootballController.java#L24), [BackendSecretFilter.java](src/main/java/com/boxscore/backend/security/BackendSecretFilter.java#L25), and [HealthController.java](src/main/java/com/boxscore/backend/controller/HealthController.java#L32).

No explicit provider timeout, retry, circuit breaker, request budget, pagination loop, or backend cache is configured. No `@Scheduled` job, sync writer, or global exception handler exists. `DatabaseStartupCheck` validates configuration and connection at startup; it does not prove that a runtime role can read or write all required tables. `DatabaseReadinessService` checks only `SELECT 1`.

### Runtime and deployment

There is one `BoxScoreApplication` entry point. The default profile is API; API controllers/security are active for `api`/`default`. `application-worker.properties` disables the web server; `WorkerSchedulingConfiguration` enables scheduling only for profile `worker`. No job is currently scheduled.

The Dockerfile has the standard `java -jar` entry point and exposes 10000; Spring listens on `${PORT:8080}`. `fly.toml` sets Fly’s internal port to 8080. Neither proves the actual Render service configuration. No Render worker manifest/start command is present. Hikari’s configured maximum pool is 4 per process; aggregate API/worker instances and Supabase connection limits must be considered.

### Frontend evidence boundary

The active working tree has no Next.js source, but the local `origin/main` Git snapshot does. In that snapshot, football requests originate in async server-side page/data modules; client components receive data as props. There were no API routes or server actions found. Deployed Vercel code was not verified.

The current `origin/main` competition list contains `CL`, `PL`, `PD`, `SA`, `BL1`, and `PPL`; the confirmed product scope instead needs `PL`, `PD`, `BL1`, `SA`, `FL1`, and a yet-unverified friendly resource. Aligning the frontend list is required for cutover. The snapshot reads `BACKEND_URL` server-side but has a legacy Fly fallback and a non-empty hardcoded fallback for `BACKEND_SECRET`; the literal is intentionally omitted. Those source-level fallbacks and the deployed revision require review before relying on Vercel-to-Render configuration.

### Relevant V4 structures

The root [schema_v4.sql](schema_v4.sql#L35) defines five application schemas and 41 application tables. Relevant tables and constraints are summarized in section 5. It defines three functions, seven triggers, 53 indexes, and enables RLS across the application schemas. The RLS loop creates no policies. The fixture has no `GRANT`, `CREATE POLICY`, or `FORCE ROW LEVEL SECURITY` statements. The live database was not contacted, so actual ownership, grants, policies, default privileges, and role attributes remain unknown.

## 4. Competition identifiers and provider coverage

The public Football-Data.org v4 lookup table currently documents these codes and competition IDs:

| Product scope | V4 code | Public lookup ID | Public evidence / account status |
|---|---:|---:|---|
| English Premier League | `PL` | `2021` | Listed in current lookup table and public Free Tier coverage; this account’s authenticated access is not verified. |
| Spanish La Liga / Primera Division | `PD` | `2014` | Listed in current lookup table and public Free Tier coverage; this account’s authenticated access is not verified. |
| German Bundesliga | `BL1` | `2002` | Listed in current lookup table and public Free Tier coverage; this account’s authenticated access is not verified. |
| Italian Serie A | `SA` | `2019` | Listed in current lookup table and public Free Tier coverage; this account’s authenticated access is not verified. |
| French Ligue 1 | `FL1` | `2015` | Listed in current lookup table and public Free Tier coverage; this account’s authenticated access is not verified. |
| International Friendlies | **Unknown** | **Unknown** | Not listed as a competition in the current public v4 lookup table or public coverage page. This does not prove no account-specific or differently named resource exists. Do not assign a guessed code or substitute another competition. |

Sources: [official v4 lookup table](https://docs.football-data.org/general/v4/lookup_tables.html), [competition resource documentation](https://docs.football-data.org/general/v4/competition.html), and [public coverage page](https://www.football-data.org/coverage). The competition documentation describes the authenticated competition list as the way to see what the authenticated client can access. No authenticated request was made here. The five league entries are therefore **publicly listed**, not verified for the user’s key/account. Exact access, season coverage, and current-season IDs remain unknown.

The worker and catalog design are competition-configurable, so International Friendlies can be enabled later without redesign. Keep it in the desired product scope, but do not bootstrap or schedule it until its provider resource/code and account access are confirmed. A missing entitlement is a provider availability limitation, not a reason to substitute another competition.

Before catalog bootstrap, the worker/operator must obtain the authenticated `/competitions` list to verify which requested competitions the account can access, then read each supported `/competitions/{code}` resource and use its `currentSeason`/season data to establish the current season ID and dates. These provider catalogue resources are documented but are not implemented in the current Java client. Do not hardcode a season year or infer the current season from the machine date. Public documentation describes these endpoints and response fields; account-specific values remain an external verification gate.

## 5. V4 table mapping and schema capability

### Canonical and provider identity

| Purpose | V4 tables and relevant columns/constraints | Proposed operation |
|---|---|---|
| Provider registration | `integration.providers`: `id`, `name`, `code`, `base_url`, `is_active` | Provision one approved provider row before references. The V4 script does not insert one. Do not invent a provider code in implementation. |
| Competition bootstrap | `catalog.competitions`: `sport_id`, `name`, `short_name`, `code`, `competition_type`, country/logo fields; `UNIQUE (sport_id,name)` | Create/resolve canonical competition under the approved sport. `code` is not unique in the DDL, so bootstrap must verify uniqueness for supported route codes. |
| Provider competition ID | `integration.competition_refs`: `provider_id`, `competition_id`, `external_id`, `external_code`, `raw_data`, `last_synced_at`; unique provider/external ID and provider/competition | Store provider numeric ID as text and the human code separately. Never use external ID as the canonical UUID. |
| Season bootstrap | `catalog.seasons`: `sport_id`, `competition_id`, `name`, `start_date`, `end_date`, `is_current`; unique `(competition_id,name)` | Create only approved current season(s). The correct current season ID/name must come from the authenticated provider response or approved catalog input. |
| Provider season ID | `integration.season_refs`: `provider_id`, `season_id`, `external_id`, `raw_data`, `last_synced_at`; unique provider/external ID and provider/season | Resolve numeric/provider season ID through this table. Do not equate it to a calendar-year string. |
| Stage/group | `catalog.competition_stages`: `sport_id`, `competition_id`, `season_id`, `name`, `stage_type`, `sequence_number`, `group_name`; unique `(season_id,name)` | Map labels to an approved stage row. There is no provider stage reference table; if stable provider stage identity is required, review a schema addition. |
| Team identity | `catalog.sport_entities`: `sport_id`, `entity_type`, `display_name`, `short_name`, country/image fields; `catalog.teams`: subtype fields; `integration.entity_refs`: `provider_id`, `entity_id`, `external_id`, `external_name`, `raw_data`, `last_synced_at` | Resolve provider team ID to a canonical entity UUID; ensure it has the matching `catalog.teams` subtype. `UNIQUE(provider_id,external_id)` prevents duplicate mapping to multiple entities; `UNIQUE(provider_id,entity_id)` limits one provider reference per canonical entity. |
| Venue identity | `catalog.venues`; `catalog.teams.venue_id`; `integration.venue_refs` | Persist only with a stable provider venue ID and unambiguous reference. Team `venue` text alone is not an identity key. |
| Event identity | `events.sport_events`: sport, competition, season, stage, venue, `scheduled_at`, status, detail, round/matchday, attendance, `last_updated_at`; `integration.event_refs`: `event_id`, provider `external_id`, `external_status`, raw data, `last_synced_at`; unique provider/external ID and provider/event | Resolve provider match ID through `event_refs`; persist canonical event UUID and map provider status to the constrained V4 status set. Preserve unknown original status in reference data and raise a quality issue. |
| Participants | `events.event_participants`: `event_id`, `sport_id`, `entity_id`, `entity_type`, role/order, `is_home`, result, final score; unique `(event_id,entity_id)` | Resolve both teams through entity refs, then upsert participant rows. Home/away is an explicit relationship, not derivable from ID order. |
| Period scores | `events.event_period_scores`: participant, `period_number`, `period_type`, score, `is_final`; unique `(participant_id,period_number,period_type)` | Map only after defining Football-Data.org duration semantics for full-time, half-time, extra time, and penalties. Preserve null separately from zero. |
| Officials | `events.event_officials`: event, name, role, country | Supports current referee-name display. There is no official external-reference table, so provider official IDs cannot be safely canonicalized using this schema alone. |
| Standings grouping | `events.standings_snapshots`: sport, competition, season, provider, `snapshot_date`, `stage_name`, `group_name`, `table_type`; only primary key plus `(id,sport_id)` unique | One row should represent latest state for one provider/competition/season/stage/group/table grouping. No natural uniqueness constraint exists for that grouping. |
| Standings entries | `events.standing_entries`: snapshot, sport, entity, position, played/W/D/L, points, score-for/against/difference, form/status; unique `(snapshot_id,entity_id)` | Replace entry set for the selected snapshot. This prevents duplicate team entries inside one snapshot, not duplicate snapshot rows for the same grouping. |
| Other standings values | `events.standing_metrics`: entry, metric code, numeric/text value; unique `(standing_entry_id,metric_code)` | Use only for required values with no direct entry column. Delete dependent metrics before entries if replacing rows; the FK is not cascading. |
| Run and item state | `ops.sync_runs`, `ops.sync_run_items` | Record scope/status/counters, pages, errors, and bounded item progress. `sync_runs` has no `job_id` FK; metadata can retain the job ID, but referential integrity is absent. `sync_run_items` has no unique scope key. |
| Job and claim | `ops.sync_jobs`: enabled, priority, attempts, next-run/attempt, `locked_by`, `locked_until`, `heartbeat_at`, error fields and configuration; check requires lock owner/expiry to be both null or both non-null | Atomically claim one job row and use a per-claim token in `locked_by`. The column is text and is not unique, but uniqueness is needed only per job row and claim protocol. No database trigger enforces token validation on canonical writes. |
| Checkpoint and coverage | `ops.sync_checkpoints`: job, scope key, checkpoint key/value; unique `(job_id,scope_key,checkpoint_key)`. `ops.sync_coverage`: provider/resource/scope, dates, status, counts, last run; unique `(provider_id,resource_type,scope_key)` | Keep one authoritative checkpoint per job/scope/key. Update it with the corresponding data chunk in the same transaction. Coverage is latest-scope summary, not a substitute for item/run history. |
| Quality and request diagnostics | `ops.data_quality_issues`, `ops.provider_request_log` | Record safe identity/field errors, run linkage, status, duration, and quota information. Neither table has a natural uniqueness constraint for issue/request deduplication. Never log credentials or auth headers. |

### Constraints, functions, triggers, and indexes relevant to ingestion

- Provider references enforce `UNIQUE(provider_id, external_id)` and `UNIQUE(provider_id, canonical_id)` for competitions, seasons, entities, events, and venues. The metric reference table instead has `UNIQUE(provider_id, external_code)` plus two partial unique indexes for its mutually exclusive metric targets. These support idempotent provider ID resolution; they do not authorize name-based merging.
- Event constraints include `UNIQUE(event_id, entity_id)` on participants and `UNIQUE(participant_id, period_number, period_type)` on period scores. Event status is constrained to `SCHEDULED`, `LIVE`, `PAUSED`, `FINISHED`, `POSTPONED`, `CANCELLED`, `SUSPENDED`, `ABANDONED`, or `UNKNOWN`; provider values outside this set need explicit normalization and preservation.
- Operations constraints include valid run/item/job/coverage statuses; nonnegative counters; lock owner/expiry paired nullability; `UNIQUE(job_id,scope_key,checkpoint_key)` for checkpoints; and `UNIQUE(provider_id,resource_type,scope_key)` for coverage. There is no unique job schedule key, run-item scope key, or data-quality issue key.
- `events.validate_event_metric_value()` is attached to `events.event_metrics`; `analytics.validate_season_stat_value()` is attached to `analytics.season_stat_values`. They validate metric value type/scope, not synchronization behavior.
- `public.set_updated_at()` fires on updates to `catalog.sport_entities`, `events.sport_events`, `ops.sync_jobs`, `ops.sync_coverage`, and `ops.data_quality_issues`. No trigger claims jobs, writes status history, advances checkpoints, or updates standings.
- Relevant read/sync indexes include `idx_events_competition_date`, `idx_events_season`, `idx_events_status`, `idx_event_participants_entity`, `idx_event_participants_event`, `idx_standings_competition_date`, `idx_standing_entries_entity`, `idx_event_refs_event`, `idx_sync_runs_status`, `idx_sync_runs_provider_time`, `idx_sync_items_run_status`, `idx_sync_items_retry`, `idx_sync_jobs_next_run`, partial `idx_sync_jobs_lease`, both checkpoint indexes, and coverage/provider indexes. Reference external-ID lookup is supported by each corresponding unique constraint. There is no dedicated team display-name/alias search index; validate search performance on representative staging data before deciding whether indexing changes are needed.

### Atomic latest-only standings policy

V4 can support **atomic replacement** but does not enforce latest-row uniqueness by itself:

1. Compute a stable grouping key from provider, competition, season, stage, group, and table type.
2. Serialize writers for that key (recommended: PostgreSQL transaction-level advisory lock, or a dedicated single job/lease per key with the same invariant). Then locate/reuse the existing snapshot row; create it only if none exists.
3. In one transaction update the snapshot’s `snapshot_date`, delete old `standing_metrics` for its entries, delete old entries, insert the validated replacement rows, and update run/item/coverage/checkpoint state.
4. Commit all together. PostgreSQL readers see the old committed set until commit and the new set after commit; they do not see an intermediate empty/partial table. On rollback, old entries remain.
5. `UNIQUE(snapshot_id,entity_id)` prevents duplicate team rows in that snapshot. Repeating the replacement with the same validated payload is idempotent.

The approved minimal database safeguard is the following constraint on the actual V4 columns:

```sql
ALTER TABLE events.standings_snapshots
ADD CONSTRAINT uq_standings_snapshot_scope
UNIQUE NULLS NOT DISTINCT (
    provider_id,
    sport_id,
    competition_id,
    season_id,
    stage_name,
    group_name,
    table_type
);
```

`NULLS NOT DISTINCT` is necessary because `stage_name`, `group_name`, and `table_type` are nullable; ordinary PostgreSQL unique constraints otherwise allow multiple rows with null grouping values. PostgreSQL supports this clause from version 15 onward ([PostgreSQL 15 constraints](https://www.postgresql.org/docs/15/ddl-constraints.html), [unique indexes](https://www.postgresql.org/docs/15/indexes-unique.html)), and the local Testcontainers fixture uses PostgreSQL 17. The production Supabase PostgreSQL version must still be verified. This constraint creates the natural one-row-per-provider/sport/competition/season/group/table key and supports `INSERT ... ON CONFLICT ON CONSTRAINT` for the stable snapshot row. It does not add columns or change the V4 data model. The SQL above is a documented future operation only; it was not executed.

Before applying the constraint, run a read-only duplicate-group preflight on the target database. If existing rows conflict, review and preserve/resolve their entries before DDL; do not silently delete history or select a winner. Adding the constraint also requires the target runtime role to have the appropriate DDL/provisioning operation performed by the separate schema administrator. Keep the existing application group lock as an additional serialization mechanism.

The current SQL does not include `sync_run_id` on a standings snapshot. The latest run can be related through `ops.sync_coverage.last_sync_run_id` and the run item’s scope, but there is no direct FK from snapshot to run. `ops.sync_runs` also has no `job_id` column; using its `metadata` JSON is possible but lacks a foreign key. Add `job_id UUID REFERENCES ops.sync_jobs(id)` only if owner requires relational job/run audit rather than metadata convention.

## 6. Final synchronization architecture and lifecycle

### Component flow

```mermaid
flowchart LR
  subgraph Vercel
    FE[Next.js server loaders]
  end
  subgraph Render_API[Render API service]
    C[Existing compatibility controllers]
    R[Read services and response mapper]
    RR[JDBC read repositories]
  end
  subgraph Render_Worker[Persistent Render worker]
    S[Job scheduler/claim loop]
    H[Football-Data.org HTTP adapter and DTOs]
    V[Validation, normalization, identity resolution]
    W[Bounded transactional writer]
    OR[Ops and canonical JDBC repositories]
  end
  P[Football-Data.org v4]
  DB[(Supabase PostgreSQL V4)]
  FE --> C --> R --> RR --> DB
  S --> H --> P
  P --> H --> V --> W --> OR --> DB
```

### Lifecycle

1. **Eligibility:** worker reads enabled `ops.sync_jobs` with due `next_run_at` and null/due `next_attempt_at`; priority ordering is centrally defined (recommend lower numeric value first).
2. **Atomic claim:** in one short transaction select one eligible job `FOR UPDATE SKIP LOCKED`, set a random per-claim token in `locked_by`, set `locked_until`/`heartbeat_at`, and insert the `RUNNING` sync run. Commit before network activity.
3. **Run items:** create stable work scopes for the selected competition/season/date window. Since no unique run-item scope constraint exists, create them once transactionally and have a single coordinator own the run.
4. **Request:** build an allowlisted GET, send the provider token from worker-only configuration, apply configured timeouts and page/scope bounds. Do not open a database transaction around HTTP.
5. **Request logging:** store safe path template, run/item, start/end, status, timing and quota headers in `ops.provider_request_log`. Exclude credentials and sensitive query values.
6. **Parse/validate:** deserialize into provider DTOs. Reject malformed required identifiers and invalid dates/scores. Distinguish absent, null, empty collection, zero, and request failure.
7. **Identity resolution:** resolve provider IDs through `integration.*_refs`; load canonical parents. Unknown/conflicting IDs stop dependent writes, create or increment an `ops.data_quality_issues` record, and leave the item partial/failed. Do not match by name alone.
8. **Persist:** in bounded transactions upsert canonical parent/reference rows, events, participants, scores or standings. Keep provider HTTP outside transactions. Unique reference constraints make provider-resource retries idempotent.
9. **Checkpoint/progress:** in that same transaction update canonical writes, `ops.sync_run_items` cursor/counters, `ops.sync_checkpoints`, `ops.sync_runs` counters, and relevant coverage counts. Never advance the checkpoint independently of its data commit.
10. **Terminal state:** mark run `COMPLETED`, `PARTIAL`, or `FAILED`; update job success/error/next-run fields; update coverage status and last-complete time only when scope completeness criteria pass; release the lease with a compare-and-set on the claim token.
11. **Retry:** transient network/5xx/429 errors set a future retry time and preserve the last committed cursor. Permanent authentication, entitlement, or invalid-scope errors do not hot-loop. Rejected records may allow page progress only if the rejection and counts are committed and coverage is marked partial.

### Claim, renewal, and stale worker protection

- `ops.sync_jobs.locked_by` can hold a unique opaque token per claim (not merely a stable hostname). Claiming can be atomic using `FOR UPDATE SKIP LOCKED` or one conditional `UPDATE ... WHERE locked_until IS NULL OR locked_until <= now() RETURNING ...`.
- Heartbeats/renewals and releases must compare both `job id` and current token. Never release another worker’s lease.
- Before every write chunk, start a transaction, lock the job row, verify `locked_by` still equals the token and `locked_until` is valid, and hold that row lock through canonical writes and checkpoint commit. Set transaction/statement bounds shorter than the renewed lease. A process returning from a slow provider call after losing its token discards the response.
- PostgreSQL can serialize compliant application writers with the existing job row and, for standings, a transaction-level group advisory lock. However, V4 has no lease generation/fencing column, no trigger that validates the token on canonical writes, and no item-level lease. Thus stale-write safety is **application-enforced**, not an invariant enforced on every possible database writer. Keep one worker instance and one coordinator initially; test expired-lease and delayed-response races before enabling multiple instances.
- A crash during a chunk rolls the transaction back and leaves the prior checkpoint. A crash after commit resumes at the next committed checkpoint. A network response received but not persisted may be fetched again; GET and reference upserts make this safe.

### Representative competition and standings flows

```mermaid
sequenceDiagram
  participant Worker
  participant Ops as ops tables
  participant Provider as Football-Data.org
  participant Resolver as Identity/normalization
  participant DB as V4 canonical tables
  Worker->>Ops: Claim competition fixture job; create run/item
  Worker->>Provider: GET bounded matches scope (outside DB transaction)
  Provider-->>Worker: JSON + HTTP/quota metadata
  Worker->>Resolver: Parse DTO, validate, resolve team/competition/season refs
  Resolver-->>Worker: Canonical commands or quality issues
  Worker->>DB: Begin bounded transaction; verify lease token
  Worker->>DB: Upsert event, event_refs, participants, scores
  Worker->>Ops: Update counters, coverage, item cursor, checkpoint
  Worker->>DB: Commit data and progress atomically
```

```mermaid
sequenceDiagram
  participant Worker
  participant Provider as Football-Data.org
  participant DB as V4
  participant API as Spring API
  Worker->>Provider: GET standings for configured competition/season
  Provider-->>Worker: standings tables
  Worker->>DB: Begin transaction; validate job token and lock grouping key
  Worker->>DB: Reuse latest snapshot row; replace entries/metrics; update timestamp
  Worker->>DB: Update checkpoint and coverage in same transaction
  Worker->>DB: Commit (readers see old table until commit)
  API->>DB: SELECT snapshot + entries after commit
  DB-->>API: Complete new standings set
```

## 7. Approved refresh schedule

These are the approved initial operational defaults. They are centrally configurable and are not claims about provider guarantees. Store them in one validated `@ConfigurationProperties(prefix="sync")` group and use them to calculate `ops.sync_jobs.next_run_at`; do not scatter refresh constants in job classes. These properties do not yet exist in the application.

The shorter upcoming-fixture interval takes precedence: a fixture within 48 hours uses 15 minutes, not the within-7-days hourly cadence. Suppress high-frequency polling when there is no stored upcoming or active match in the relevant bucket. Retain the 6-hour current-season discovery poll so newly published/rescheduled fixtures can still be found. Stop polling a competition when its verified current season is complete, and resume when provider competition data identifies a new current season.

| Resource | Approved initial interval | Conditions/configuration property | Request impact and priority |
|---|---|---|---|
| Upcoming fixtures, more than 7 days away | 6 hours | `sync.refresh.upcoming.far=PT6H` | 4 requests/day for one aggregate five-league request; up to 20/day if separate per competition. Discovery cadence when no nearer known activity exists. |
| Upcoming fixtures, within 7 days | 1 hour | `sync.refresh.upcoming.within-seven-days=PT1H` | 24/day aggregate; up to 120/day per competition. |
| Upcoming fixtures, within 48 hours | 15 minutes | `sync.refresh.upcoming.within-48-hours=PT15M` | 96/day aggregate; up to 480/day per competition. This shorter interval supersedes hourly polling. |
| In-progress matches | 2 minutes | `sync.refresh.matches.in-progress=PT2M` | 720/day aggregate; up to 3,600/day per competition if there is active-match activity all day. Highest request priority. Stop when terminal. |
| Recently completed, first 2 hours | 5 minutes | `sync.refresh.matches.recent-completed-first-two-hours=PT5M` | Up to 288/day aggregate; up to 1,440/day per competition while matches occupy this window through the day. |
| Recently completed, after 2 hours until 24 hours | 30 minutes | `sync.refresh.matches.recent-completed-after-two-hours=PT30M` | Up to 44/day aggregate; up to 220/day per competition while this window is active. Stop after 24 hours. |
| Standings | 6 hours | `sync.refresh.standings=PT6H` | 20/day for the five documented league competitions; International Friendlies is not assumed to have standings. |
| Team profiles | 7 days | `sync.refresh.team-profiles=P7D` | If entitled, one competition-team list per league is about 5 requests/week; otherwise refresh only newly discovered/changed teams, one request per team. Deduplicate across competitions. |

The public provider documentation describes a global `/matches` endpoint with a comma-separated `competitions` filter, plus date and status filters; the current Java client does not implement that request. The daily figures assume one aggregated request per time bucket across the five documented leagues. In an active-all-day upper-cadence case, this is approximately **1,176 match requests plus 20 standings requests = 1,196/day**, before profiles, catalogue refresh, initial bootstrap, retries, or International Friendlies. If calls are made separately for each league, the same calculation is approximately **5,880 match requests plus 20 standings requests = 5,900/day**. Activity-aware suppression lowers real use, but these figures show why quota verification is mandatory. The unresolved friendly scope is excluded. Provider documents `dateTo` as exclusive; preserve that behavior. See [official quickstart](https://www.football-data.org/documentation/quickstart), [v4 lookup tables](https://docs.football-data.org/general/v4/lookup_tables.html), and [response quota headers](https://docs.football-data.org/general/v4/lookup_tables.html).

Set the automated request ceiling to **70% of the verified available quota**; reserve 30% for recovery and unexpected demand. Centrally configure `sync.provider.automated-quota-fraction=0.70`, quota units/limit from verified account data, and `sync.provider.max-concurrency=1` initially. Use `X-RequestsAvailable` and `X-RequestCounter-Reset` when returned. Apply a shared token bucket so the worker’s schedule, retries, and any temporary API proxy traffic cannot independently spend the same allowance. Prioritize in-progress matches, then fixtures within 48 hours, recent completions, standings, farther fixtures, and team profiles. Stagger due jobs to avoid bursts. When the 70% budget is reached, defer lower-priority work and expose stale coverage; do not pretend all intervals remain achievable. Retry only temporary failures with bounded exponential backoff/jitter; do not retry permanent authentication, entitlement, or malformed-request failures indefinitely.

The five league codes are documented publicly, but account entitlements and quota are not verified. Do not activate production schedules until the authenticated competition list and quota behavior are checked. International Friendlies remains disabled until its actual provider resource/code and access are established.

## 8. Security and credentials

| Credential/configuration | Runtime | Recommendation |
|---|---|---|
| `FOOTBALL_API_KEY` | Worker after cutover; API also needs it only while old proxy routes remain | Server-side only; never include in Vercel/browser source, JSON, provider request logs, or exception messages. Worker profile should own the provider client once the API is DB-backed. |
| `BACKEND_SECRET` / `X-Backend-Secret` | API and Next.js server caller during current shared-secret design | Keep server-side and fail closed. It gates `/api/football/**` but is not end-user authentication. Verify the deployed Vercel build; current local frontend snapshot has a non-empty fallback. |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | API and worker, separately configured per Render service | Keep server-side, use different least-privilege credentials for API reader and worker writer. The existing Java configuration uses these names. |
| Render `PORT` | API service | Spring listens on `${PORT:8080}`. Do not force a conflicting fixed port without verifying Render settings. |

The simplest safe boundary that fits the responsibilities is two database roles: an API reader with only needed `SELECT` grants and a worker writer with narrowly scoped `SELECT`/`INSERT`/`UPDATE` grants. Neither should own schema objects or have `BYPASSRLS` by default. This is modest operational overhead and prevents the API runtime from holding the worker’s write credential. Do not assume the actual Supabase roles exist or are configured this way.

The V4 SQL enables RLS but creates no policies or grants. A connection and `SELECT 1` do not prove table access. Obtain a read-only inventory of live owners, grants, policies, role attributes, and default privileges or verify a representative staging environment before implementation. Do not connect to production as part of this ADR.

If “service-role credential” means Supabase’s privileged Data API/service-role key, it is not a substitute for the Java JDBC username/password. A shared service-role credential bypasses RLS protections for the Supabase API path and carries broad write risk; sharing equivalent BYPASSRLS/write access between API and worker also defeats their runtime boundary. Avoid that arrangement unless verified provider/platform constraints make it necessary and the owner explicitly accepts the risk.

If the available Supabase setup cannot provide two custom non-owner runtime roles, the approved fallback is one custom non-owner JDBC login with only the union of required API `SELECT` and worker `SELECT`/`INSERT`/`UPDATE` grants, with verified RLS policies and no DDL/delete privileges. The API repository remains read-only by application design, but compromise of the API process could exercise worker write permissions; this is the accepted increased blast radius for that contingency. Keep the credential exclusively in the two server services, isolate/monitor the API, and separate roles when the platform permits. A privileged shared `service_role`/BYPASSRLS identity is not an acceptable fallback. Actual Supabase role capabilities remain unverified; no permission changes were made.

Startup validates DB connection, while API `/ready` currently checks only `SELECT 1`. Future health probes must not call Football-Data.org. Worker health should be represented through process supervision and job heartbeat/freshness, not an HTTP server.

## 9. API compatibility plan

`FootballDataService` currently returns provider JSON directly. The frontend snapshot consumes provider-style nested objects and numeric IDs; examples below are schematic, not live responses. Public v4 documentation has examples for standings and match resources, but the deployed Vercel revision and exact current frontend types still require confirmation.

| Route | Existing shape and frontend use | Canonical read / ID mapping | Missing, stale, and errors |
|---|---|---|---|
| `GET /api/football/competitions/{code}/standings` | Object with `competition`, `season`, and `standings[]`; each standing has `stage`, `type`, `group`, and `table[]`; rows include position/team/played/W-D-L/points/goals. Homepage and standings page use the first relevant table. | Resolve code via approved competition mapping; select approved current season/group snapshot; join entries and entity refs to expose provider team IDs. | Complete-empty returns provider-compatible empty table plus freshness metadata. Never-synced returns an explicit not-ready response; stale last-good may return 200 with freshness; failed refresh does not erase last-good. |
| `GET /api/football/competitions/{code}/matches?dateFrom=&dateTo=` | Object containing `competition`, `resultSet` and `matches[]`; each match has numeric ID, UTC date/status, competition and home/away teams, scores. Fixtures/calendar use date filters. | Resolve competition, filter canonical `scheduled_at`, join participants, event refs, teams and provider refs. Convert UUIDs to provider numeric IDs. | Preserve date semantics and deterministic sort. Define bounded result size and no-match versus unsynced scope. Database failure is not an empty success. |
| `GET /api/football/matches/{matchId}` | One provider-shaped match object with teams, status, competition/season, score, referee names and lastUpdated where present. | Resolve numeric provider match ID through `integration.event_refs`; join event, participants, periods, officials and refs. | Unknown ID returns a not-found result; stale record can be served with additive freshness metadata. No live-provider fallback after migration. |
| `GET /api/football/teams/{teamId}` | One team object; UI uses id/name/shortName/TLA/crest/area/venue/founded/website/club colors where present. | Resolve provider ID via `integration.entity_refs`; join `sport_entities`, `teams`, optional venue and reference metadata. | Missing provider ref is distinct from a missing team; do not return canonical UUID in `id`. |
| `GET /api/football/teams/{teamId}/matches` | Object with `matches[]`; UI derives history/form/points from match status/scores. | Resolve team ID and query events via event participants; join provider event/team refs. | Restrict to synchronized current-season/supported competition scope, expose coverage/freshness, and define order/size. Do not imply full career history. |
| `GET /api/football/teams?name=` | Search response with `teams[]`; UI matches name or shortName and then fetches detail/history. | Search canonical names/short names/aliases and return provider numeric IDs. | Define omitted-name, multiple-match, and no-provider-reference behavior. If no row is in current supported scope, return a valid empty search result, not a provider fallback. |

Representative response shapes (illustrative only):

```json
{
  "competition": { "id": 2021, "code": "PL", "name": "Premier League" },
  "season": { "id": 7000, "startDate": "<date>", "endDate": "<date>" },
  "standings": [
    {
      "stage": "<provider-stage>",
      "type": "TOTAL",
      "group": null,
      "table": [
        {
          "position": 1,
          "team": { "id": 65, "name": "<team>", "shortName": "<short>", "tla": "<code>", "crest": "<url>" },
          "playedGames": 0, "form": null, "won": 0, "draw": 0,
          "lost": 0, "points": 0, "goalsFor": 0,
          "goalsAgainst": 0, "goalDifference": 0
        }
      ]
    }
  ],
  "dataAsOf": "<UTC timestamp>",
  "coverageStatus": "COMPLETE"
}
```

```json
{
  "competition": { "id": 2021, "code": "PL", "name": "Premier League" },
  "resultSet": { "count": 1, "first": "<date>", "last": "<date>", "played": 0 },
  "matches": [
    {
      "id": 123456,
      "utcDate": "<UTC timestamp>",
      "status": "SCHEDULED",
      "homeTeam": { "id": 65, "name": "<home>" },
      "awayTeam": { "id": 66, "name": "<away>" },
      "score": { "winner": null, "fullTime": { "home": null, "away": null } }
    }
  ],
  "dataAsOf": "<UTC timestamp>",
  "coverageStatus": "COMPLETE"
}
```

The examples deliberately retain provider numeric IDs. `dataAsOf` and `coverageStatus` are proposed additive fields and are not currently emitted. Verify exact response requirements against the deployed Vercel revision before treating these samples as a locked contract.

### Response-state semantics

| State | Storage signal | API behavior recommendation |
|---|---|---|
| Never synchronized | No canonical rows and no completed coverage record (or coverage `UNKNOWN`) | Return an explicit not-ready/unavailable status; do not return an empty successful dataset. |
| Successfully synchronized and legitimately empty | Completed run, coverage `COMPLETE`, fetched/persisted counts both zero for that scope | Return provider-compatible empty collection and fresh `dataAsOf`/coverage metadata. |
| Stale data exists | Last good canonical state retained; coverage `STALE` or last-complete time older than target | Serve last good response with stale/freshness metadata. |
| Synchronization failed | Failed run/item; preserve previously committed canonical data and last-complete timestamp | Serve stale last-good data if present; otherwise explicit 503/error state. Do not mask failure as empty success. |
| Provider resource not entitled/unavailable | Permanent provider error recorded in run item/request log and quality/coverage metadata; V4 coverage enum has no `UNAVAILABLE` state | Use `FAILED` coverage plus a safe explicit error code/metadata for entitlement failure. Return explicit unavailable response when no last-good data exists. Do not retry indefinitely or silently substitute a different competition. |

## 10. Runtime, deployment, rollback, and data recovery

### Runtime arrangement

```text
Next.js on Vercel
    └── server-side calls with X-Backend-Secret
        └── Spring Boot API (api profile, Render)
            └── API-reader JDBC role ── Supabase V4

Spring Boot worker process (worker profile, separate Render service)
    ├── Football-Data.org key
    └── worker-writer JDBC role ── Supabase V4
```

Use the existing `BoxScoreApplication` entry point and `SPRING_PROFILES_ACTIVE=worker` for a separate service. `application-worker.properties` disables the web server; worker scheduling is profile-specific. Use a unique worker claim token; on shutdown, stop claiming work, finish/rollback the current bounded transaction, and let unfinished leases expire or release them with token comparison. This graceful behavior is future work.

### Unverified deployment settings

- Render service branch/image, start command, assigned `PORT`, health check, instance count, API environment, worker environment, and worker shutdown behavior are not present in the repository.
- `fly.toml` is Fly configuration and is not evidence of Render settings. Docker `EXPOSE 10000` does not set Spring’s listening port; Spring uses `PORT` or 8080. Confirm Render wiring rather than assuming either value.
- Current Hikari maximum is four connections per process. Set API and worker pools against the Supabase connection limit and the maximum number of replicas; do not multiply a safe single-process pool into an unsafe aggregate.
- No production credentials were inspected. Do not put provider key, DB credentials, or write role values in the API frontend or browser build.
- The Docker build skips tests. `schema_v4.sql` is currently untracked and Maven’s test resource configuration copies it from the repository root; a clean build context missing that file cannot reproduce the Testcontainers fixture. Resolve repository fixture tracking before relying on CI verification.

### Cutover and rollback

Keep the existing provider implementation until provider parsing, persistence, and DB-backed compatibility tests pass. Use a non-production V4 database for ingestion rehearsal. Cut over API reads behind a reversible configuration/feature switch only after comparing response fields, IDs, coverage and freshness. Do not fall back silently from DB reads to the provider on a user request: that would hide synchronization failure and spend quota unpredictably.

Rolling back a Vercel or Render deployment rolls back code, **not database contents**. A bad committed standings replacement or event upsert remains in PostgreSQL after application rollback. The replacement transaction prevents partial tables, but after a bad transaction commits the prior latest state is gone under the latest-only policy. Before production write enablement:

1. Verify Supabase’s backup/PITR capability and retention for the project; account plan is unknown.
2. Rehearse restore to an isolated database and document the recovery point objective.
3. Preserve last-good data by never deleting/replacing until the full incoming scope validates and the single transaction is ready to commit.
4. For provider-correctable errors, re-fetch and replace the affected scope; for data corruption or provider unavailability, restore from verified backup/PITR. Re-deploying old code alone is not data recovery.
5. Do not purge any pre-existing snapshots or data during this phase without separate approval; the latest-only rule applies to future refresh behavior unless a cleanup is explicitly approved.

## 11. Operational verification status

Architecture choices in this table are delegated and approved; none is being asked again. “Verified” refers to repository/public-document evidence or the approved design, not to an unperformed deployment test.

| Item | Status | Evidence and next action |
|---|---|---|
| Public provider identifiers for the five leagues | **Verified** | Public v4 lookup table lists `PL` 2021, `PD` 2014, `BL1` 2002, `SA` 2019, and `FL1` 2015. |
| Account entitlements for those five and International Friendlies code/access | **Requires external verification before deployment** | Public tier information is not account-specific. Check the authenticated competition listing/dashboard. Friendlies remains desired but disabled until its actual resource/code and access are established; no substitute is approved. |
| Current season IDs and dates | **Requires external verification before deployment** | Use authenticated competition data (`/competitions` and `/competitions/{code}`); current IDs are not in this checkout and must not be hardcoded. |
| Refresh intervals and 70% automated request budget | **Verified** | User approved the intervals and budget fraction in section 7. Actual quota, request headers and sustainable workload remain external checks; do not activate the production schedule until verified. |
| Supabase API-reader/worker-writer grants, RLS, role attributes and credentials | **Requires external verification before deployment** | Root fixture enables RLS but contains no policies/grants. Inspect actual metadata/role behavior in an authorized way or use a staging project. Do not assume RLS alone protects access. |
| Standings null-safe uniqueness definition | **Verified** | The local V4 columns support the documented constraint. PostgreSQL `NULLS NOT DISTINCT` is available from PostgreSQL 15; the Testcontainers fixture uses PostgreSQL 17. Verify production Supabase version and duplicate-group preflight before provisioning. |
| Atomic job claim, per-claim identity, lease renewal and stale-writer guard | **Verified** | Existing `locked_by`, `locked_until`, `heartbeat_at`, and row locking support the approved application protocol without another column. It is not enforced by a trigger; validate in concurrency/failure tests before production. |
| Unknown-ID handling and conflict policy | **Verified** | Approved policy maps to existing provider references and `ops.data_quality_issues`; no name-only merge or automatic reassignment. |
| Exact provider response fixtures and deployed frontend response expectations | **Requires external verification before deployment** | Backend currently returns untyped `JsonNode`; local `origin/main` is not proof of the deployed Vercel revision. Capture/redact representative responses and verify deployed revision before compatibility cutover. |
| Render API/worker commands, profiles, ports, health checks and service count | **Requires external verification before deployment** | Repository contains Dockerfile and `fly.toml`, not Render service configuration. Verify dashboard commands and `PORT`; `fly.toml` is not Render evidence. |
| Schema fixture CI reproducibility | **Requires a user decision** | `schema_v4.sql` is untracked in current Git state while Maven test resources copy it from the repository root. Decide separately whether/how to track it; this ADR does not change Git tracking. |

## 12. Implementation gates

No gate is started by this ADR. Changes below are expected future scope, not authorization.

### Gate 1 — Environment and database access verification

- **Scope/dependencies:** Obtain safe metadata evidence for actual staging/live role setup without exposing values; verify RLS, grants, defaults, connection mode, TLS, connection limits, and Render network path. Resolve whether a staging DB can mirror V4. Keep production unmodified.
- **Expected components:** Deployment environment settings, role/access runbook, readiness/startup configuration if needed.
- **Tests:** Startup with missing/invalid DB config; disposable PostgreSQL; staging role can perform only required read/write operations; `/ready` does not call provider.
- **Complete when:** API-reader and worker-writer capabilities and limits are documented and tested; no owner/service-role credential is silently shared.
- **Risk:** V4 fixture does not define permissions; connectivity tests alone are insufficient.

### Gate 2 — Competition/season catalog bootstrap and identity resolution

- **Scope/dependencies:** Verify account access for the five documented leagues, investigate the desired International Friendlies resource/code without substitution, identify current seasons from provider competition data, and run the approved controlled catalog bootstrap. Define stage and identity-conflict workflow.
- **Expected components:** Bootstrap data operation against existing tables, `integration` and `catalog` repositories, provider reference resolver, issue recording.
- **Tests:** Repeatable bootstrap; same external ID maps to same UUID; conflict/unknown ID stops dependent writes; no name-only merge; current-season FK consistency.
- **Complete when:** All currently available approved competitions/season/provider/sport parents and initial mappings are reviewable and idempotent; International Friendlies remains configured as desired but disabled until verification if unavailable.
- **Risk:** No baseline rows are in the schema script; unsupported competition or incomplete enumeration would leave silent coverage gaps.

### Gate 3 — Provider integration and parser tests

- **Scope/dependencies:** Worker-only HTTP adapter; central configuration; timeouts, response metadata, DTOs and validation for in-scope resources; account-entitled endpoints only.
- **Expected components:** `provider.footballdata` client/DTOs, `sync` normalization commands, redacted fixtures.
- **Tests:** Mock provider responses for all used resources; null/empty/zero values; status and score variants; malformed JSON; 429/5xx/permanent errors; no real key/API call.
- **Complete when:** Parser behavior and unknown-field policy are deterministic, and request logs omit secrets.
- **Risk:** Current backend has no typed DTO or provider response fixtures; public docs do not prove account entitlements.

### Gate 4 — First persistence vertical slice

- **Scope/dependencies:** Apply the documented standings uniqueness constraint to a disposable PostgreSQL fixture after duplicate preflight; choose one current-season competition fixture or standings slice after Gates 1–3; implement identity resolution and bounded transactions.
- **Expected components:** JDBC repositories for catalog/integration/events/standings; a separately reviewed V4 provisioning SQL change for `uq_standings_snapshot_scope`; transactional writer; run/coverage updates.
- **Tests:** Testcontainers against the updated disposable fixture; null-group uniqueness; idempotent `ON CONFLICT`; retry replacement; FK conflicts; rollback mid-chunk; null/zero semantics; API never observes partial standings; no production DB.
- **Complete when:** One resource can be imported, safely retried, and audited without advancing a checkpoint on failed persistence; repeated grouping snapshots are rejected by the database constraint.
- **Risk:** Existing duplicate grouping rows must be reviewed before adding the constraint. Do not delete or consolidate existing production rows without separate approval.

### Gate 5 — Worker scheduling, leases, retries, checkpoints and coverage

- **Scope/dependencies:** Approved persistent Render worker and refresh/budget configuration; vertical slice exists.
- **Expected components:** Worker coordinator, atomic job claim repository, token renewal/release, retry policy, bounded dispatcher, shutdown hook, request log and coverage updates.
- **Tests:** Two competing claimers; lease expiry; delayed stale response; process crash before/after transaction commit; retry idempotency; quota circuit; graceful shutdown. Test with disposable PostgreSQL and mocked HTTP.
- **Complete when:** Repeated/restarted jobs cannot duplicate canonical rows, stale tokens cannot commit after reassignment, and checkpoint/progress are atomic with data.
- **Risk:** No DB fencing trigger/generation exists; safety depends on every write path following the token protocol. The approved initial deployment remains one worker instance.

### Gate 6 — Database-backed API and compatibility mapping

- **Scope/dependencies:** Sufficient canonical data in non-production staging; deployed frontend contract and missing-data semantics approved.
- **Expected components:** Read repositories/services, compatibility DTO mapper, updates to existing controller delegation, `api` profile only reads DB, health endpoint cleanup.
- **Tests:** MockMvc/contract fixtures for all six routes; numeric IDs; fields consumed by Vercel; current-season filters/sorts/date boundaries; empty/stale/failed/unavailable behavior; no provider calls; readiness without provider.
- **Complete when:** Existing UI request/response paths remain compatible, API reads canonical rows only, and errors/freshness are explicit.
- **Risk:** `origin/main` differs from the unknown deployed revision; frontend currently lists different competitions than the confirmed scope.

### Gate 7 — Deployment, cutover and rollback validation

- **Scope/dependencies:** All previous gates; Render/Vercel revisions, ports, secrets, roles, and schedule approved; Supabase backup/PITR restore rehearsed.
- **Expected components:** Render API and persistent worker service configuration, separate env values/roles, Vercel server-side settings, cutover flag/runbook, monitoring and rollback procedure.
- **Tests:** Staging deploy; API/worker separation; port and health checks; outage/quota behavior; backup restore; cutover then code rollback while DB remains intact; connection pool aggregate under configured replicas.
- **Complete when:** API no longer requires provider requests on normal reads, worker operates within approved budget, stale data/failures are observable, and data recovery is rehearsed.
- **Risk:** Code rollback does not restore database contents; no Render configuration or account backup policy is verified here.

## 13. Explicit risks and limitations

1. International Friendlies has no verified Football-Data.org v4 competition code or account entitlement. It remains unresolved and must not be replaced silently.
2. Exact account access for all five public league codes and exact current-season IDs are unverified because no authenticated provider request/account inspection was performed.
3. Actual Supabase permissions are unverified. RLS enablement alone is not access control evidence; fixture grants/policies are absent.
4. The live V4 definition has no natural uniqueness constraint for standings grouping. The approved implementation design adds the documented null-safe constraint after a read-only duplicate preflight and production PostgreSQL-version check; the DDL remains a separately reviewed future operation.
5. Lease safety is implemented by application protocol, not enforced by a fencing column/trigger. Concurrency and stale response tests are mandatory before scaling beyond one worker.
6. `ops.sync_runs` does not reference `ops.sync_jobs` by FK; operational correlation needs metadata convention or an approved schema addition.
7. The root SQL fixture is untracked in the current Git state and is a test resource source; clean CI reproducibility must be resolved.
8. Public frontend evidence is from local `origin/main`, not deployed Vercel. Current source competition options conflict with the confirmed product scope and contains legacy URL/secret fallbacks.
9. No account quota, historical/current-season coverage, actual Render configuration, connection mode, or backup/PITR capability was verified.
10. This ADR is design-only. It makes no schema/data changes, does not approve credentials, and does not authorize Phase 7 implementation.

## Final status

The user delegated and approved the remaining architecture choices in this ADR. No further architecture decision is pending. External verification gates remain before activating provider synchronization or deploying the database-backed cutover: account entitlements and current seasons, quota, Supabase roles/RLS and PostgreSQL version, duplicate-group preflight, Render/Vercel configuration, and deployed frontend compatibility. These are evidence and operational checks, not open design questions. This closure does not execute schema DDL, change application code, or itself authorize production deployment.

FINAL DESIGN APPROVED — READY FOR PHASE 7
