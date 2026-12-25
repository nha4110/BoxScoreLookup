# Premier League Provider Season and Team Evidence (Gate 4)

- **Acquisition timestamp:** `2026-12-25T04:28+07:00`
- **Endpoint:** `GET https://api.football-data.org/v4/competitions/PL/teams`
- **HTTP status:** `200 OK`
- **HTTP attempts:** `1` (zero retries)
- **Shared rate-limiter admissions:** `1` (1 reservation inserted into `ops.provider_request_log`)
- **Application data written:** None (no season, team, catalogue, or fixture writes)
- **Backup limitation note:** Production backup/recovery is unavailable on the current Supabase plan. The owner accepts this limitation for the bounded provider evidence acquisition. No application catalogue or fixture data was written during this operation.

## Competition

- **Provider competition ID:** `2021`
- **Code:** `PL`
- **Name:** `Premier League`

## Season

- **Provider season ID:** `2502`
- **Start date:** `2026-08-21`
- **End date:** `2027-05-30`
- **Current matchday:** `17`

## Returned Teams (`20` total, `20` unique IDs)

| Provider Team ID | Name | Short Name | TLA | Venue |
| ---: | :--- | :--- | :--- | :--- |
| `57` | Arsenal FC | Arsenal | ARS | Emirates Stadium |
| `58` | Aston Villa FC | Aston Villa | AVL | Villa Park |
| `61` | Chelsea FC | Chelsea | CHE | Stamford Bridge |
| `62` | Everton FC | Everton | EVE | Goodison Park |
| `63` | Fulham FC | Fulham | FUL | Craven Cottage |
| `64` | Liverpool FC | Liverpool | LIV | Anfield |
| `65` | Manchester City FC | Man City | MCI | Etihad Stadium |
| `66` | Manchester United FC | Man United | MUN | Old Trafford |
| `67` | Newcastle United FC | Newcastle | NEW | St. James' Park |
| `71` | Sunderland AFC | Sunderland | SUN | Stadium of Light |
| `73` | Tottenham Hotspur FC | Tottenham | TOT | Tottenham Hotspur Stadium |
| `322` | Hull City AFC | Hull City | HUL | Kingston Communications Stadium |
| `341` | Leeds United FC | Leeds United | LEE | Elland Road |
| `349` | Ipswich Town FC | Ipswich Town | IPS | Portman Road Stadium |
| `351` | Nottingham Forest FC | Nottingham | NOT | The City Ground |
| `354` | Crystal Palace FC | Crystal Palace | CRY | Selhurst Park |
| `397` | Brighton & Hove Albion FC | Brighton Hove | BHA | The American Express Community Stadium |
| `402` | Brentford FC | Brentford | BRE | Griffin Park |
| `1044` | AFC Bournemouth | Bournemouth | BOU | Vitality Stadium |
| `1076` | Coventry City FC | Coventry City | COV | Coventry Building Society Arena |

## Validation Results

- HTTP status 2xx: **PASS** (`200`)
- Competition code is `PL` and ID is `2021`: **PASS**
- Season object, `id`, `startDate`, `endDate` present: **PASS**
- Teams array non-empty (`20` rows): **PASS**
- Every team has valid numeric ID and non-empty name: **PASS**
- Duplicate provider team IDs: **0 (PASS)**
