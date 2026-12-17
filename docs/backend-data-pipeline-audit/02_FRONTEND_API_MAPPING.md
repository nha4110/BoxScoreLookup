# 02 — Frontend API Mapping

## Scope

This maps frontend files on origin/main; the local Backend branch contains no frontend files. All football loaders are in App Router server modules (no "use client" on page/data modules). Client components such as fixture cards and calendar grids receive data as props and perform formatting/filtering only. No route handlers, API routes, or server actions were found.

## Feature-to-request map

| Feature | Current source / function | Destination and parameters | Fields used / transformation | Cache and errors |
|---|---|---|---|---|
| Homepage league ticker/top-five and featured league goals | src/app/page.tsx, getLeagueStandings(code) | BACKEND_URL + /api/football/competitions/{code}/standings; six parallel calls for CL, PL, PD, SA, BL1, PPL | Table rows use team ID/name, position, points, W/D/L, goals for, goal difference. Top-five slice; CL leaders sort by goal difference or goals scored; other leagues choose highest goals-for team. Bar sizes calculated from rows. | Revalidate 3600s. Non-OK/network returns []; UI renders unavailable states. |
| Full standings | src/app/sports/football/standings/page.tsx, StandingsTable() | /api/football/competitions/{code}/standings; query selection league slug/code or legacy competition code | Position, team ID/name, played, W/D/L, points. Point bar percent relative to maximum. | Revalidate 60s. HTTP/exception/empty table rendered as messages. |
| Daily fixture list | src/app/sports/football/fixtures/_components/fixtures-list.tsx, fetchMatches() in fixtures-data.ts | /api/football/competitions/{code}/matches?dateFrom={selected-1 day}&dateTo={selected+1 day}; provider v4 dateTo exclusive, then browser-local date filtering | Match ID, home/away team ID/name/crest/TLA, competition ID/name/code, UTC date, status, full-time scores. Deduplicate by ID, fill display competition metadata, sort UTC timestamp; LocalFixturesList filters by local calendar day. | cacheDuration: past-only 30d; future single-day 5m; today 30s; otherwise 15m. Errors return empty plus message; successful empty array renders “No fixtures scheduled.” |
| Monthly calendar indicators | calendar-navigator.tsx, MonthlyCalendar() | Same matches route over month start minus a day through month end plus a day; selected competition | Uses match UTC date, converted via Intl.DateTimeFormat in browser local timezone for indicator day. Calendar dates and month shifts are computed locally. | Same fetch cache policy. On error, grid still renders without indicators. Suspense fallback is an empty grid, not alternate data. |
| Fixture standings panel | standings-insights.tsx, StandingsInsights() | /api/football/competitions/{code}/standings | First five rows’ position, team name, points | Revalidate 3600s. Failure logged and shown as unavailable. |
| Match details | match-stats/page.tsx, fetchMatchData() | /api/football/matches/{matchId}; matchId query parameter validated as digits | ID, UTC date/status, competition metadata, stage/group/matchday, teams/crests, score full/half-time/winner/duration, referee names, lastUpdated. Calculates W/D/L from score. UTC formatting. | Next use cache; finished: stale 300s, revalidate 86400s, expire 604800s; otherwise stale 15s, revalidate 30s, expire 300s. Non-OK/schema/network errors become user messages. Live states are blocked from detail rendering. |
| Team profile/history/analytics | team-stats/page.tsx, fetchApi() and TeamStatsContent() | By ID: /teams/{id} + /teams/{id}/matches in parallel. By name: /teams?name={encoded}, then details + matches if exact normalized name/shortName found. | Profile: team fields name, shortName, TLA, crest, area, venue, founded, website, club colors. Matches: ID/date/status/competition/teams/scores. Calculates form, W/D/L, goals, goal difference, season points pacing. | Details/search 86400s; matches default 900s. HTTP 429 gets special message; other HTTP/network errors generic. Failed matches become empty list; profile can remain while match error displays. |

Competition display mapping in fixtures/standings: CL, PL, PD, SA, BL1, PPL. Fixtures defaults to PD; standings defaults to PL.

## Destination consistency and secrets

All current main-branch backend calls build URLs from process.env.BACKEND_URL but fall back to the older Fly hostname. Render URL is not hard-coded in source. Every request adds X-Backend-Secret, but code also has a hard-coded fallback literal when BACKEND_SECRET is absent. The literal is omitted from this document. No NEXT_PUBLIC_* reference or frontend FOOTBALL_API_KEY reference was found in origin/main.

The fetch helpers are in server-component modules (not client modules), so source evidence indicates the header is added on the Next.js server-to-Spring request. Client components receive data only. Verify the deployed Vercel revision/build before treating this as production fact.

## Time and presentation transformations

- API dates use UTC/ISO strings; fixture page date labels use UTC.
- Fixture kickoff card uses browser local timezone, and localDateKey() determines which local date receives a match.
- Monthly markers also use browser local timezone, so a late UTC kickoff can appear on the previous/next local day.
- Match detail displays UTC; team history formats date in UTC.
- Team analytics filters finished matches with scores and derives points as 3/1/0.

## No current data fallback source

Main-branch fixtures have an empty calendar/empty fixtures UI fallback and Suspense loading states. They do not switch to local fixture data or another provider. Local components are presentation/filtering code; no hardcoded football dataset was found. Homepage/standings/team/match pages similarly degrade to empty/error UI.
