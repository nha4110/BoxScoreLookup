# 01 — Current System Audit

## Evidence boundary

Backend evidence is from the active Backend branch (HEAD at audit time). Frontend evidence is from origin/main because the active branch contains no frontend source. origin/main is the newest frontend branch in this local Git metadata, but the deployed Vercel revision is unknown. The repository has no V4 SQL, Supabase metadata, Render Blueprint, tests, or CI workflow. No .env values were read.

## Current architecture

~~~mermaid
flowchart LR
  UI[Next.js pages / Vercel]
  BE[Spring Boot controllers]
  Filter[BackendSecretFilter]
  Svc[FootballDataService]
  Provider[Football-Data.org v4]
  DB[(Supabase — stated target, not connected in source)]
  Worker[No worker in repository]
  UI -->|server-side GET + X-Backend-Secret| Filter
  Filter --> BE --> Svc -->|X-Auth-Token| Provider
  Provider --> Svc --> BE --> UI
  Svc -. no current connection .- DB
  Worker -. absent .- Provider
~~~

The frontend has now moved its football requests to Spring in origin/main. The backend then proxies directly to Football-Data.org and returns the upstream status/body. It does not normalize into domain DTOs or read/write Supabase. Browser/client components render server-fetched props; I found no frontend API route or server action.

## Backend components

- BoxScoreApplication: Spring Boot entry point; excludes JDBC datasource and Hibernate JPA auto-configuration.
- FootballController: six football GET routes, all delegated to FootballDataService.
- FootballDataService: hard-coded Football-Data.org v4 base URL, FOOTBALL_API_KEY injection, path/query construction, X-Auth-Token, JSON parsing, upstream status passthrough.
- BackendSecretFilter: requires BACKEND_SECRET for /api/football/**; rejects with 401. /health and /api/health are excluded.
- HealthController: local static /health; /api/health makes several sequential provider calls.
- StartupDiagnostics: logs presence booleans for keys and database URL names; does not connect to database.

There are no DTOs beyond raw Jackson JsonNode, persistence models, repository layer, cache, timeout/retry policy, scheduler, worker, migrations or tracked test sources. football.api-url in properties is not used by the client, which hard-codes the same provider URL.

## Deployment evidence

Dockerfile builds/runs Java 21 as non-root, uses Maven, skips tests in image build, and declares EXPOSE 10000. application.properties listens on PORT or defaults to 8080. fly.toml points to port 8080 and Fly. This checkout does not contain Render configuration, so actual Render deployment, command, port assignment, environment variables and health checks are unknown.

## Confirmed risks

1. origin/main has a Fly hostname as the fallback for BACKEND_URL; if Render URL configuration is missing, frontend server requests target Fly.
2. Multiple server-rendered loaders use a hard-coded non-empty fallback for X-Backend-Secret. Its literal is intentionally omitted here. This defeats fail-closed configuration and can produce a secret mismatch or insecure shared credential.
3. The backend does not connect to Supabase despite the task’s stated V4 target.
4. /api/health spends provider quota and exposes exception message details; it should not be used as frequent liveness.
5. The frontend and backend each contain provider-related configuration; the frontend currently reaches Spring on main, but backend still owns provider integration.

## Unknowns

V4 table definitions, keys, RLS policies, grants, actual service roles, database connectivity, deployed frontend commit, Render service config, provider plan/entitlements, and live provider response behavior are unavailable from this repository. See 05_DATABASE_FIELD_MAPPING.md and 10_IMPLEMENTATION_ROADMAP.md.
