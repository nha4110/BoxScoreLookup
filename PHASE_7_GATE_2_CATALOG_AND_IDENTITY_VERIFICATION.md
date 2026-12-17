# Phase 7 — Gate 2: Catalog and Identity Verification

## Result

**`GATE 2 INCOMPLETE — IMPLEMENTED; DATABASE AND AUTHENTICATED CATALOG VERIFICATION BLOCKED`**

The controlled bootstrap implementation and unit tests compile and pass. Gate 2 has not passed: the PostgreSQL/Testcontainers integration suite could not execute because Docker access to `\\.\pipe\docker_engine` is denied in this PowerShell process, and no local PostgreSQL server tools are installed. No authenticated Football-Data.org catalogue snapshot was supplied, so no real current-season/provider season IDs, dates, or account entitlements could be verified. No production/provider calls were made and no identifiers were invented.

## Implementation

- `CatalogBootstrap` accepts an explicitly approved provider code and explicit catalogue input. It creates/activates the approved provider and Football sport, validates the whole input before writes, limits competitions to the five public league codes approved in the Phase 6 ADR, and requires explicit provider competition ID, season ID, season name, and dates from an authorized catalogue source. No provider code is synthesized or hardcoded; the actual approved provider code remains unverified and required as operator-supplied input.
- International Friendlies is not enabled. Its provider code and entitlement remain unknown; unknown codes throw `UnsupportedProviderIdentifierException` before any repository write.
- `CatalogBootstrapRepository` uses only V4 tables and columns. It resolves rows by existing UUID or provider external ID. It never merges by name. Existing name/code/reference conflicts raise `IdentityConflictException`; provider references are never reassigned or silently overwritten.
- Bootstrap uses the Spring transaction boundary. Repeating identical input resolves to the same canonical UUIDs and reference rows. Current season IDs and season names are supplied, never computed from a year or machine date.
- Read-only `resolveCompetition` and `resolveSeason` methods resolve provider external IDs to canonical UUIDs and throw `UnknownProviderIdentityException` when absent.
- The operation accepts only explicitly supplied competitions; it does not discover or persist teams, arbitrary competitions, historical seasons, or backfill data.

## V4 database mappings

The mapping was checked against root `schema_v4.sql`:

| Purpose | V4 object/columns used |
|---|---|
| Provider | `integration.providers(name, code, base_url, description, is_active)`; V4 has unique `name` and `code`. Provider name and documented v4 base URL are fixed; the provider code must be passed explicitly after approval because no code was established by Phase 6 evidence. |
| Football sport | `catalog.sports(name, slug, description, is_active)`; V4 has unique `name` and `slug`. |
| Competition | `catalog.competitions(sport_id, name, short_name, code, competition_type, country_name, country_code, is_active)`; uniqueness is `(sport_id,name)`, while `code` itself is not unique. Implementation explicitly checks code and name agree. |
| Competition provider identity | `integration.competition_refs(provider_id, competition_id, external_id, external_code, raw_data)`; V4 unique constraints are `(provider_id,external_id)` and `(provider_id,competition_id)`. |
| Current season | `catalog.seasons(sport_id, competition_id, name, start_date, end_date, is_current)`; V4 unique `(competition_id,name)`, composite sport/competition FK, and ordered-date check. |
| Season provider identity | `integration.season_refs(provider_id, season_id, external_id, raw_data)`; V4 unique constraints are `(provider_id,external_id)` and `(provider_id,season_id)`. |

No SQL/schema/configuration migration was added. The provider rows and competition values in the bootstrap are implementation constants for the approved source/scope; provider external season IDs and season names/dates remain required caller-supplied verified data.

## Competition scope

The Phase 6 ADR lists public lookup IDs `PL`/2021, `PD`/2014, `BL1`/2002, `SA`/2019, and `FL1`/2015. These public IDs inform approved code/name checks; they do not establish this account's access. Current provider competition IDs and current-season IDs must still come from authenticated provider catalogue data. The bootstrap permits provider catalogue input for these codes and rejects all others. It does not substitute a different competition for International Friendlies.

## Test coverage and evidence

New tests:

- `CatalogBootstrapTest`: rejects unsupported codes, mismatched approved names, and missing season identifiers before writes.
- `CatalogBootstrapIntegrationTest`: uses the actual root V4 SQL in disposable PostgreSQL 17; covers same-input idempotency and canonical UUID stability, reference table mappings, competition/season external-ID conflicts without overwrite, reused season ID before duplicate canonical season creation, and unknown competition with no writes.

Command run with session-level `JAVA_HOME`/`PATH` and a workspace-local Maven cache:

```powershell
mvn "-Dmaven.repo.local=D:\GitHub\BoxScoreLookup\.mvn-cache-phase7" "-Dtest=CatalogBootstrapTest" test
```

Result: **BUILD SUCCESS; 3 tests, 0 failures, 0 errors, 0 skipped.** The final full verification attempted all four catalog integration cases; they were skipped because Testcontainers received `AccessDeniedException` opening `\\.\pipe\docker_engine`. None of those skipped tests count as integration verification.

## Unresolved items

1. Obtain an authorized sanitized catalogue snapshot from the correct provider account and verify exact current competition IDs, season IDs, season names/dates, and entitlements for all five leagues.
2. Resolve whether International Friendlies maps to any confirmed provider competition resource/code and whether the account is entitled. Keep it disabled until confirmed.
3. Run the disposable PostgreSQL 17 integration tests in an environment where Docker/Testcontainers is accessible. Then inspect resulting rows and constraint behavior under the actual V4 script.

**Gate 2 is not complete and must not be treated as passed.** No Gate 4 work has started.
