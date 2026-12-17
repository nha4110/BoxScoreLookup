# 03 — Backend API Mapping

## Current endpoints

All football routes are guarded by BackendSecretFilter and require X-Backend-Secret. Every route delegates to FootballDataService; responses are raw ResponseEntity<JsonNode> rather than application DTOs.

| Endpoint | Method | Controller method | Service method | Upstream dependency | Main frontend consumer on origin/main |
|---|---|---|---|---|---|
| /api/football/competitions/{code}/standings | GET | getCompetitionStandings | getCompetitionStandings | Football-Data /competitions/{code}/standings | Home, standings, fixtures insights |
| /api/football/competitions/{code}/matches?dateFrom=&dateTo= | GET | getCompetitionMatches | getCompetitionMatches | /competitions/{code}/matches | Daily fixtures and monthly calendar |
| /api/football/matches/{matchId} | GET | getMatch | getMatch | /matches/{id} | Match details |
| /api/football/teams/{teamId} | GET | getTeam | getTeam | /teams/{id} | Team profile |
| /api/football/teams/{teamId}/matches | GET | getTeamMatches | getTeamMatches | /teams/{id}/matches | Team history/analytics |
| /api/football/teams?name= | GET | getTeams | getTeams | /teams?name= | Team-name lookup |
| /health | GET | HealthController.readiness | None | None | Hosting/liveness candidate |
| /api/health | GET | HealthController.health | Multiple methods | Multiple upstream calls (6 checks; sample-match check may call matches and match) | No frontend consumer found |

## Provider-client behavior

FootballDataService uses a Spring RestClient builder with hard-coded base URL https://api.football-data.org/v4. It reads FOOTBALL_API_KEY; if blank, it throws IllegalStateException on call. It sends X-Auth-Token, builds optional nonblank query values for dates and team name, reads JSON with ObjectMapper, and preserves upstream HTTP status.

No explicit connect/read timeout, retry, circuit breaker, validation, provider-specific error mapping, cache, database access, rate-header recording or response DTO mapping appears in the source. Transport and parse exceptions can propagate to Spring defaults. The app excludes JDBC/JPA auto-configuration; there is no DB repository.

application.properties declares football.api-url and football.api-key, but the service does not bind those properties; URL is literal and key is injected directly using the environment variable expression. This is a duplicated/inconsistent config source.

## Security boundary

BackendSecretFilter fails application startup for missing/blank BACKEND_SECRET. It covers only /api/football/**; health routes are public. Comparison uses MessageDigest.isEqual. This is a shared-secret caller gate, not user authentication. The frontend main branch sends the header from server-side loaders but contains a literal fallback if the Vercel environment value is absent; see 02_FRONTEND_API_MAPPING.md. Never move this value into a client component.

## Tests and operations

pom.xml includes spring-boot-starter-test, but no tracked src/test files are present. No GitHub workflow is present. Docker image build uses -DskipTests. fly.toml shows Fly, while stated target is Render; actual Render runtime configuration is unknown.
