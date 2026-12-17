# 08 — Proposed Backend API Design

This is a target API proposal. Current backend only has football pass-through routes and no database/DTO layer. Preserve current frontend route shapes first where practical, but return stable application DTOs and add freshness metadata. Exact database table mappings are blocked on V4 SQL review.

## Proposed read endpoints

| Method and URL | Query | Response shape | Logical data | Pagination/cache |
|---|---|---|---|---|
| GET /api/sports | enabled optional | SportSummary[] | catalog sports | Cursor/page; cache long |
| GET /api/competitions | sport, enabled | CompetitionSummary[] | competitions + provider-supported configuration | Cursor/page; cache minutes-hours |
| GET /api/competitions/{competitionId}/seasons | includeArchived | SeasonSummary[] | seasons | Cache hours |
| GET /api/competitions/{competitionId}/standings | seasonId, type, stage, group, asOf | StandingsResponse{rows,snapshotAt,sourceStatus} | standings snapshot | Cache short; ETag/Last-Modified optional |
| GET /api/competitions/{competitionId}/matches | seasonId, from, to, status, page, size | Page<MatchSummary> | match + participants + score | Indexed pagination; short for future/live, longer completed |
| GET /api/matches/{matchId} | None | MatchDetail | match, teams, officials, optional events | Short live / longer finished |
| GET /api/teams/{teamId} | None | TeamDetail | team + provider refs not exposed | Cache hours |
| GET /api/teams/{teamId}/matches | season/date/status/page | Page<MatchSummary> | matches and participants | Cursor/page |
| GET /api/teams/{teamId}/statistics | seasonId, scope | TeamStatistics | derived analytics from match history or snapshots | Cache minutes-hours |
| GET /api/matches/{matchId}/events | type optional | MatchEvent[] | incidents/lineups when supported | Cache by status/tier |
| GET /api/matches/{matchId}/statistics | period optional | MetricValue[] | event/analytics metrics | Cache by final/live state |
| GET /api/competitions/{competitionId}/scorers | season/page | Page<ScorerSummary> | scorers/person/team | Only if plan/data scope approved |

The existing /api/football/** routes should remain compatibility aliases during migration. Request/response DTOs should contain canonical IDs and ISO-8601 UTC timestamps, nullable scores, status and optional dataAsOf/freshness fields. Do not expose provider credentials or internal DB identifiers.

## Errors

Use predictable error envelopes with stable code, message, request/correlation ID and optional retryable flag. Distinguish validation (400), missing resource (404), unavailable DB (503), and internal error (500). Read API should not synchronously call external provider. Sync freshness should be represented as stale/last-updated metadata rather than turning provider failure into an API failure when stored data exists.

## Security and caching

Replace the global shared-secret browser-server dependency with an explicit trust model before public rollout. Keep provider/database secrets server-side. If Vercel server components call Spring, require server-side secret only; do not ship it through NEXT_PUBLIC_*. Apply narrow public read policy/rate controls appropriate to product. Cache by all query dimensions, including season, date range, status, table type/group and snapshot. Avoid cache-sharing across different scopes.

Exact DTO fields, schema tables, access control, and cache headers require V4 SQL and product decisions.
