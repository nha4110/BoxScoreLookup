# Database and Schema (v4)

- **Source of truth:** `schema_v4.sql` (fresh-install definition only; never run against Supabase)
- **Verified online target:** Supabase project `hjtpukoshoykqcjrsvgz`, database `postgres`, `PostgreSQL 17.12`
- **Schema version:** `4` (`BoxScoreLookup V4 - Multi-Sport Sync Foundation`)

## Application-Owned Schemas & Online Audit Counts (2026-12-25)

All counts verified under `TRANSACTION_READ_ONLY=on`:

| Schema | Table | Row Count | Category |
| :--- | :--- | ---: | :--- |
| `public` | `database_schema_version` | 1 | Schema metadata |
| `integration` | `providers` | 1 | Canonical catalogue |
| `catalog` | `sports` | 1 | Canonical catalogue |
| `catalog` | `competitions` | 5 | Canonical catalogue |
| `integration` | `competition_refs` | 5 | Canonical catalogue |
| `catalog` | `seasons` | 0 | Reference data (missing) |
| `integration` | `season_refs` | 0 | Reference data (missing) |
| `catalog` | `sport_entities` | 0 | Reference data (missing) |
| `catalog` | `teams` | 0 | Reference data (missing) |
| `integration` | `entity_refs` | 0 | Reference data (missing) |
| `events` | `sport_events` | 0 | Imported football data |
| `events` | `event_participants` | 0 | Imported football data |
| `integration` | `event_refs` | 0 | Imported football data |
| `ops` | `provider_request_log` | 0 | Shared rate limiter |

## Canonical Catalogue (Verified Online)

- **Provider:** `code=FOOTBALL_DATA_ORG`, `name=Football-Data.org`, `base_url=https://api.football-data.org/v4`, `active=true`
- **Sport:** `name=Football`, `slug=football`, `active=true`
- **Approved competitions** (all `type=LEAGUE`, `active=true`, `sport=football`):
  - `BL1` (`Bundesliga`, `Germany/DE`) → `2002`
  - `FL1` (`Ligue 1`, `France/FR`) → `2015`
  - `PD` (`Primera Division` / `La Liga`, `Spain/ES`) → `2014`
  - `PL` (`Premier League`, `England/GB`) → `2021`
  - `SA` (`Serie A`, `Italy/IT`) → `2019`
- **Excluded:** International Friendlies (absent).

## Integrity & RLS Summary

- Zero duplicates or orphaned references across all 8 SQL integrity checks (`ORPHAN_COMP_REFS`, `DUP_PROVIDER_CODES`, `DUP_SPORT_SLUGS`, `DUP_COMP_CODES`, `DUP_COMP_EXT_IDS`, `ORPHAN_SEASON_REFS`, `ORPHAN_ENTITY_REFS`, `ORPHAN_EVENT_REFS`).
- All 14 checked tables have RLS `enabled=true` and `available=true` privileges for the verified `postgres` role (`effectiveRoleBypasses=true`).
- No business/fixture data has been imported yet.
