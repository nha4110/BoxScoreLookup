# Environment Variable Audit

## Scope and conclusion

Inspected all tracked repository files and searched the checkout for `System.getenv`, `@Value`, `@ConfigurationProperties`, `process.env`, `NEXT_PUBLIC_`, API authentication headers, provider URLs, `PORT`, and `.env` references. The tracked checkout contains only the Spring Boot backend, deployment files for Fly.io, and audit documents. It has no Next.js/TypeScript source, README, Render configuration, Vercel configuration, or checked-in `.env`/`.env.local`/`.env.example` before this audit.

The code does **not** match the supplied deployment context in two material ways: the provider is Football-Data.org v4 rather than API-Football, and the checked-in deployment file is `fly.toml`, not Render configuration. No frontend environment variable names can be established from this repository. These items are marked unverified instead of guessed.

No secret values were printed or copied. `.env.example` contains placeholders only.

## A. Backend environment variables

| Variable | Used by | Required? | Purpose | Default value | Where configured |
|---|---|---|---|---|---|
| `BACKEND_SECRET` | `BackendSecretFilter` (`@Value("${BACKEND_SECRET:}")`) | Required for application startup | Shared secret checked against `X-Backend-Secret` on `/api/football` and descendants | Empty placeholder in property expression; startup fails if null/blank | Render Environment for the deployed backend; locally in ignored `.env` or shell. Not configured in tracked deployment files. |
| `FOOTBALL_API_KEY` | `FootballDataService` (`@Value("${FOOTBALL_API_KEY:}")`); presence-only diagnostic in `StartupDiagnostics` | Optional for startup, required for football provider requests | Provider credential sent as upstream `X-Auth-Token` | Empty; service throws when a provider call is attempted | Render Environment for the deployed backend; locally in ignored `.env` or shell. Provider identity is inconsistent with request context: current code is Football-Data.org, not API-Football. |
| `PORT` | Spring property `server.port=${PORT:8080}`; `StartupDiagnostics` reads it for logging | Optional in local development; normally supplied by hosting platform where required | HTTP listen port | `8080` | Render Environment/platform assignment for Docker web service; locally optional. Actual Render assignment/config is not present in repository. |
| `DATABASE_URL` | `StartupDiagnostics` only, via `Environment.getProperty` | Not required; not used for database access | Presence-only startup diagnostic | No explicit default; absent is logged as false | Not needed for this backend. No datasource/database is configured. |
| `SPRING_DATASOURCE_URL` | `StartupDiagnostics` only, via `Environment.getProperty` | Not required; not used for database access | Presence-only startup diagnostic | No explicit default; absent is logged as false | Not needed for this backend. No datasource/database is configured. |

### Backend provider URL property (not an environment variable)

`football.api-url` is declared in `src/main/resources/application.properties` with a Football-Data.org v4 URL. It is **not** an environment placeholder and is not read by the service: `FootballDataService.API_BASE_URL` hard-codes the same URL. Do not add an environment variable for it based on current behavior. This duplicated, unused property is a configuration inconsistency.

The current backend's credential identifier says `FOOTBALL_API_KEY`, but its integration contract is evidenced by the hard-coded Football-Data.org v4 URL, `X-Auth-Token` header, and Football-Data.org-specific error message. An API-Football key may not work with this code. The proper API-Football environment variable name/header/base URL cannot be derived without a provider integration change or additional source.

## B. Frontend environment variables

| Variable | Used by | Required? | Purpose | Default value | Where configured |
|---|---|---|---|---|---|
| None discoverable | No frontend code or `process.env`/`NEXT_PUBLIC_` references are present | Unknown for the separately deployed frontend | Backend URL and frontend-only settings cannot be verified | Unknown | Vercel project settings cannot be determined from this checkout |

The supplied backend URL, `https://boxscorelookup.onrender.com`, was not found in tracked source. The frontend variable name, whether it is used at build or runtime, and whether frontend requests add `X-Backend-Secret` are unknown. No `NEXT_PUBLIC_` variable is evidenced. Do not create a `NEXT_PUBLIC_BACKEND_SECRET` or expose `BACKEND_SECRET` in browser code. If the frontend calls the backend directly from browsers, the current shared-secret design cannot keep its secret confidential; verify actual frontend architecture before configuring it.

## C. Optional and diagnostic variables

- `PORT` is optional locally and defaults to 8080; hosting normally supplies/assigns it.
- `FOOTBALL_API_KEY` can be absent for a process that only starts or serves local `/health`, but calls to football endpoints and the active `/api/health` check will fail without it.
- `DATABASE_URL` and `SPRING_DATASOURCE_URL` are not application requirements; they affect only presence booleans in startup diagnostics. Supplying them does not enable persistence.
- No other backend environment variable references were found. Standard Spring variables are not listed unless this source actually references them.

## Secret-handling checks

- Provider key: read by backend service and sent only in the outbound `X-Auth-Token` request header. No frontend code exists in the checkout to verify frontend exposure. The code does not use a `NEXT_PUBLIC_` provider variable.
- Backend shared secret: read by backend filter and compared with inbound `X-Backend-Secret`. No frontend code exists to determine whether it is sent server-to-server or exposed to browser code. Treat it as server-only; never place it in a `NEXT_PUBLIC_` variable.
- `.gitignore` contains `.env` and `.env.*` ignore patterns, then explicitly allows `.env.example`. Therefore `.env`, `.env.local`, and other matching local environment files are ignored while `.env.example` can be committed.
- `.dockerignore` excludes `.git`, `target`, IDE files and logs but does not exclude `.env` or `.env.*`. No `.env` file was present at audit time. For Docker build hygiene, avoid placing secrets in the build context; Render runtime variables belong in the platform environment, not a copied image file. This audit did not alter deployment settings.
- The generated `.env.example` contains only obvious replacement placeholders, no discovered credential values.

## Deployment comparison

### Render backend

Configure these in the Render backend service's Environment settings, based on current source:

1. `BACKEND_SECRET` — required for startup; use a long random secret. Keep it out of frontend browser code.
2. `FOOTBALL_API_KEY` — needed for provider-backed requests. Before adding the API-Football credential, resolve the provider mismatch: current code is built for Football-Data.org v4 and `X-Auth-Token`.
3. `PORT` — normally assigned by Render for a web service. The Spring app honors it and defaults to `8080` when absent.

The Dockerfile says `EXPOSE 10000`; Spring listens on `PORT` or `8080`. The checked-in `fly.toml` uses internal port `8080`. Docker `EXPOSE` is image metadata and does not itself change the listening socket, but the values disagree. For Render, confirm the service's assigned `PORT` and ensure Spring binds to it; the Render configuration is absent, so the actual assigned port cannot be verified here. No deployment setting was changed.

### Vercel frontend

No frontend environment variable can be named from this repository. The supplied backend URL may need to be configured in Vercel, but the expected variable name and whether it is public are unknown until the frontend request code is available. Render environment values are not automatically shared with Vercel; configure each project independently. Any browser-visible backend URL may use a `NEXT_PUBLIC_` variable if the actual frontend code expects it, but credentials such as `BACKEND_SECRET` or the provider API key must remain server-side and must not be prefixed `NEXT_PUBLIC_`.

## Missing, unused, duplicated, or inconsistent configuration

1. **Provider mismatch:** request context says API-Football; current service hard-codes Football-Data.org v4, uses `X-Auth-Token`, and names the credential `FOOTBALL_API_KEY`. Confirm intended provider before setting the key.
2. **Unused URL property:** `football.api-url` is declared in `application.properties` but `FootballDataService` ignores it and uses its own constant.
3. **Port mismatch:** Dockerfile `EXPOSE 10000`; application default and Fly internal port are `8080`. Render's assigned port is not in the repository.
4. **Frontend configuration absent:** no frontend source, backend URL reference, Vercel config, or README/deployment documentation is present. Frontend variable names and shared-secret placement remain unknown.
5. **Diagnostic-only database variables:** `DATABASE_URL` and `SPRING_DATASOURCE_URL` are checked despite database auto-configuration being disabled; they are not functional settings.
6. **Docker context ignores no env files:** `.dockerignore` does not exclude `.env` files. No such file was present, and the example uses placeholders; keep local secrets out of the Docker build context.

## Repository evidence inspected

`src/main/resources/application.properties`; all Java files under `src/main/java/com/boxscore/backend` (especially `FootballDataService`, `FootballController`, `BackendSecretFilter`, `HealthController`, `StartupDiagnostics`); `Dockerfile`; `fly.toml`; `pom.xml`; `.gitignore`; `.dockerignore`; and the tracked-file inventory. No external APIs were called and no deployment was triggered.
