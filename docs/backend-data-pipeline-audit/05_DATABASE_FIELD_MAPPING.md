# 05 — Database Field Mapping

## V4 schema audit status: blocked

The task describes a Supabase V4 schema with 41 tables across catalog, events, analytics, integration, and ops. No V4 SQL file, migration, schema dump or database metadata exists in the checked-in repository. The active backend excludes JDBC/JPA and has no Supabase integration. Therefore this document cannot truthfully identify exact table names/columns, PKs, FKs, unique constraints, indexes, RLS policies, grants, or gaps in the actual V4 design.

The following is a logical field-to-responsibility map inferred from the stated schema responsibilities, not a claim that these tables or columns exist. Replace it with a verified mapping after the V4 SQL is supplied.

| Provider/UI field | Logical responsibility | Store? | Canonical/provider-specific | Notes |
|---|---|---|---|---|
| Sport/type | catalog | Yes | Canonical | Needed for future multi-sport boundaries; not currently represented in frontend UI beyond football. |
| Competition ID/code/name/type/area/emblem | catalog + integration mapping | Yes | Canonical identity plus provider refs | Competition codes are provider-specific identifiers, not safe universal PKs. |
| Season ID/start/end/currentMatchday/winner/stages | catalog | Yes | Canonical season plus provider ref | Provider season is an attribute set on resources, not necessarily standalone API resource. |
| Team ID/name/shortName/TLA/crest/area/founded/venue/website | catalog + integration mapping | Yes, with provenance | Canonical entity plus provider fields | Metadata can change; decide whether history is required. |
| Match ID/date/status/competition/season/stage/group/matchday/venue/attendance | events + integration mapping | Yes | Canonical event plus provider ref | Include provider lastUpdated and local observed time; kickoff can change. |
| Home/away participant IDs and role | events participants | Yes | Canonical relationships | Require resolved team IDs and role uniqueness per match. |
| Full/half-time/regular-time/penalty score and winner | events score/period representation | Yes | Canonical values with source provenance | Scores can be null pre-match/live and corrected post-match. v4 score node has duration dimensions. |
| Referee/person IDs, names, roles | catalog people + event officials + provider refs | Optional | Canonical person plus source identity | Missing officials may be legitimate. |
| Lineup members, goals, assists, cards, substitutions | events | Conditional | Normalized event/person/team refs | Entitlement unverified; no current UI requirement beyond limited referee display. |
| Statistics (possession, shots, cards etc.) | analytics definitions/observations or event metrics | Conditional | Metric definition canonical; source observation provider-specific | Verify provider plan and units/types before schema commitment. |
| Standings rows (position, played, W/D/L, GF/GA/GD, points, form) | events or analytics snapshot | Yes if historical progression required | Snapshot is time-scoped | Must preserve snapshot_at, season, table type/group/stage. Latest-only overwrite loses progression. |
| Provider external IDs and payload timestamps | integration | Yes | Provider-specific | Uniqueness by provider/resource/external ID; map multiple providers to one canonical entity safely. |
| Job, run, run item, checkpoint, coverage, issue, request log | ops | Yes for resumability/observability | Operational | Need distinct states for success-empty, partial, failed, access-restricted and persistence failure. |

## RLS and backend access

RLS being enabled does not prove Spring/worker access. Access depends on DB role, schema grants, table grants, RLS policies and the connection role’s bypass behavior. No JDBC URL binding, driver, DB role, Supabase client, grants or policy definition is in repository. Do not expose database credentials in an audit; provide redacted SQL/schema definitions and role/policy structure only.

## Required next input

Supply the complete V4 SQL/migrations (secrets removed) and identify intended runtime roles/policies. Then audit all 41 tables and replace this logical mapping with exact table/column/FK/index findings before approving migrations.
