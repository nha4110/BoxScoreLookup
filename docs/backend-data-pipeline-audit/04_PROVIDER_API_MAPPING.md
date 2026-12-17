# 04 — Provider API Mapping

## Version and authentication

Code uses Football-Data.org v4 at https://api.football-data.org/v4, authentication header X-Auth-Token with backend FOOTBALL_API_KEY. The frontend main branch sends X-Backend-Secret to Spring; Spring sends provider credentials upstream. No provider key is referenced by the current frontend branch.

Public documentation: [v4 overview](https://docs.football-data.org/general/v4/index.html), [competitions](https://docs.football-data.org/general/v4/competition.html), [matches](https://docs.football-data.org/general/v4/match.html), [teams](https://docs.football-data.org/general/v4/team.html), [persons](https://docs.football-data.org/general/v4/person.html), [lookup tables](https://docs.football-data.org/general/v4/lookup_tables.html), [policies](https://docs.football-data.org/general/v4/policies.html), [pricing](https://www.football-data.org/pricing).

## Current endpoints

See 02_FRONTEND_API_MAPPING.md for feature-level use and 03_BACKEND_API_MAPPING.md for proxy mapping. Current upstream paths are:

- GET /competitions/{code}/standings
- GET /competitions/{code}/matches with optional dateFrom, dateTo
- GET /matches/{id}
- GET /teams/{id}
- GET /teams/{id}/matches
- GET /teams?name={name}

No match-unfolding header is currently set by the backend, so list responses may omit deeper match content by provider design.

## Relevant documented but currently unused endpoints

Documented resources include GET /competitions, /competitions/{id-or-code}, /competitions/{code}/teams, /competitions/{code}/scorers, /matches/{id}/head2head, /persons/{id}, /persons/{id}/matches, /areas, and /areas/{id}. These are provider documentation capabilities, not proof of account access. Confirm each using the account dashboard or provider support without putting keys into logs/chat.

Competition details expose seasons and can indicate historical coverage for the authenticated client. Match filters document season, matchday, status, stage, group, date range and pagination; dateTo is exclusive. Most list endpoints have a bounded default/maximum result size, so implement pagination based on documented limit/offset and response metadata rather than assuming one request covers a season.

Match resources can represent score, match status, competition/season, participants, venue, attendance, and lastUpdated. Deeper goals, lineups, bookings and substitutions are controlled by unfolding headers; plan access varies. Pricing lists these data points on specific tiers. The frontend explicitly says detailed match stats, lineups and player metrics are unavailable on its current tier.

## Rate limits

The public pricing page currently lists 10 calls/minute for Free, 20 for Free w/Livescores and ML Pack Light, 30 for Free + Deep Data, 60 Standard, 100 Advanced and 120 Pro. Account plan is unknown. v4 docs list response headers X-RequestsAvailable and X-RequestCounter-Reset. The current backend does not read them or handle quotas centrally. Frontend code has selective 429 messages. The docs reviewed do not establish a guaranteed Retry-After header or whether every failure consumes quota; treat these as unknown and inspect actual responses/contract later.

Do not use these limits as a schedule until plan, resource scope, pagination volume, and competition count are confirmed. Six competitions x one standings request plus one match-list request each is already 12 requests before pagination or team/match details.

## Error and consistency notes

v4 permits null values and empty lists; a missing score before completion is legitimate. Match status can progress through scheduled/timed/live/paused/finished and can include suspended, postponed, cancelled or awarded states. Completed results can be corrected. Competition standings may be unavailable for CUP/PLAYOFFS; league cups can return group tables; leagues can return TOTAL/HOME/AWAY. Provider warns old standings may not preserve deducted points, so capture own snapshots for historical progression.
