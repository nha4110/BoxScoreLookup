# 13 — Provider Data Requirements

## Evidence boundary

This document reconciles current football features with the provider fields they consume and with the provider integration present in this repository. Current API evidence is the active `Backend` branch; frontend evidence is `origin/main` because this branch has no frontend source. The deployed Vercel revision and API-Football account entitlements are not verified. Current backend code actually calls **Football-Data.org v4**, not API-Football: `FootballDataService` uses the fixed base URL `https://api.football-data.org/v4` and the `X-Auth-Token` header. `football.api-url` is declared in `application.properties` but is not used by the service.

The existing UI/server loaders consume provider-shaped responses via Spring proxy endpoints. No normalization, canonical ID mapping, database persistence, or synchronization code is present in the active backend. Consequently, the matrix below states current UI field needs and proposes import requirements; it does not assert V4 tables or provider plan access.

## UI feature needs mapped to source data

| Feature | Currently consumed data | Source scope needed for database-backed equivalent | Evidence / unresolved points |
|---|---|---|---|
| Homepage league standings and leader tiles | Competition/table group; position; team ID/name; played, won, drawn, lost, points, goals for, goal difference; derives leaders/bar widths | Competition identity, season, standings table type/group, canonical team identity, standings rows and an `as of` timestamp; persist snapshots only if historical table progression is a product feature | `origin/main: src/app/page.tsx`; code requests six competition standings in parallel. Provider account access for each competition unknown. |
| Full standings | Position, team ID/name, played/W/D/L, points; league selection | Competition + season + table group + team standings and freshness | `src/app/sports/football/standings/page.tsx`; tournament tables may have groups or no standings. |
| Fixtures and calendar | Match ID, competition ID/name/code, UTC kickoff, status, home/away team IDs/names/crests/TLAs, full-time score when present | Competition/season/match identity, status, UTC time, participants with home/away role, optional scores and stable provider references; freshness/coverage by requested date window | `src/app/sports/football/fixtures/**`; queries date windows, browser groups local dates. `dateTo` is exclusive per current provider documentation review. |
| Match details | Match and competition metadata, stage/group/matchday, teams, status, full/half-time score and winner, referee names, last update | Canonical match, competition/season, participants, optional score periods, officials/person references and update/source timestamp | `src/app/sports/football/match-stats/page.tsx`; detailed stats/lineups currently described as unavailable on current plan. Entitlements need confirmation. |
| Team profile | Team ID/name, crest, venue and related descriptive fields | Canonical team plus provider identity mapping and profile fields with source update time | `src/app/sports/football/team-stats/page.tsx`; exact rendered properties should be rechecked against deployed commit. |
| Team match history / analytics | Match history scores/status/dates and participants; frontend derives win/draw/loss and totals/trends | Same normalized match facts as fixtures plus deterministic date/competition scope; derived analytics should disclose coverage and not overstate partial history | Team history feeds calculations; no separate current provider statistics endpoint is used by these derived views. Historical coverage and pagination unknown. |
| Detailed match/player analytics | Current interface reports detailed match stats/lineups/player metrics unavailable | Would require provider competition/tier support for lineups, events, statistics, people and per-match updates, plus explicit product scope | Not a current functioning data path; do not build an assumed table/field contract from the UI placeholder. |

## Proposed provider acquisition scope

For the current feature set, the first import should be limited to competitions and seasons confirmed available to the actual provider account:

1. Discover competition and season identifiers/coverage through the provider's supported catalogue endpoints or account tooling.
2. Import competition/team references and provider-to-canonical mappings before dependent matches.
3. Import fixtures/results in bounded season/date partitions and paginate wherever response metadata indicates more rows.
4. Import standings by competition, season and table type/group. If historical standings are needed, capture snapshots at chosen points; a current standings response is not a historical table archive.
5. Refresh in-progress matches more often than completed historical records, but select cadence only after confirming account rate limit, live-data rights and product freshness targets.
6. Import detailed match events/statistics/lineups only after checking exact API-Football or Football-Data.org plan coverage and mapping semantics. Do not assume similarly named fields or IDs match across providers.

Every imported object should retain its provider name, provider object ID, retrieval/update timestamp and mapping quality. Preserve raw payload snapshots only if retention/privacy/cost policy permits; do not put request credentials or authorization headers in raw logs. Treat provider nulls, corrected results, postponed/cancelled states, groups and season boundaries explicitly. A complete empty result must be distinguishable from a failed/incomplete request.

## Provider conflict and decision needed

The user context says API-Football is the external provider, but the inspected backend source uses Football-Data.org. No API-Football endpoint, host, token header, client, or environment binding was found in active backend code. Before database import work, decide whether the intended source is Football-Data.org, API-Football, or both. If both are intended, document authority per entity/field, cross-provider identity matching, usage rights, rate budget, and conflict-resolution rules; do not merge their IDs as if interchangeable.

The presence of `FOOTBALL_API_KEY` in existing Spring properties configures the Football-Data.org token. It does not establish API-Football compatibility. Current source exposes no configurable provider URL despite the `football.api-url` property.

## References

- [Football-Data.org v4 documentation](https://docs.football-data.org/general/v4/index.html)
- [Football-Data.org pricing and plans](https://www.football-data.org/pricing)
- [API-Football documentation](https://www.api-football.com/documentation-v3)

Provider plan access, current response shape, competition/history availability and contract terms remain unverified because no external API was called and no account evidence was available.
